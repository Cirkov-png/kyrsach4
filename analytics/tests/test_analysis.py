"""All examples in this module are explicitly synthetic technical fixtures."""
import json
from itertools import permutations

import numpy as np
import pytest
from fastapi.testclient import TestClient
from scipy.stats import rankdata

from main import app
from analysis import adjust_bh, compute, spearman_pair
from models import AnalysisRequest


@pytest.fixture
def payload():
    return {
        "schemaVersion": 1,
        "jobId": "12345678-1234-4234-8234-123456789abc",
        "source": {"name": "Synthetic technical fixture", "platform": "archive", "datasetKind": "synthetic", "partial": False},
        "period": {"from": None, "to": None},
        "parameters": {"maxClusters": 5, "seed": 42},
        "posts": [{"id": "p1", "publishedAt": "2026-01-01T10:00:00Z", "text": "Example text", "hashtags": [], "likes": 2, "replies": None, "reposts": 0}],
    }


@pytest.fixture
def client(monkeypatch):
    monkeypatch.setenv("ANALYTICS_TOKEN", "x" * 32)
    with TestClient(app) as client:
        yield client


def post(client, payload):
    return client.post("/analyze", json=payload, headers={"X-Analytics-Token": "x" * 32})


def test_short_contract_statistics_and_missing_zero_values(payload):
    result = compute(AnalysisRequest.model_validate(payload))
    assert result["jobId"] == payload["jobId"]
    assert result["schemaVersion"] == 1
    assert result["sample"] == {"count": 1, "textCount": 1, "metricsAvailable": {"likes": 1, "replies": 0, "reposts": 1}, "from": "2026-01-01T10:00:00Z", "to": "2026-01-01T10:00:00Z", "synthetic": True, "partial": False}
    assert result["overview"]["averageTextLength"] == 12
    assert result["overview"]["metrics"]["likes"] == {"total": "2", "available": 1, "mean": 2.0}
    assert result["overview"]["metrics"]["replies"] == {"total": "0", "available": 0, "mean": None}
    assert result["activity"] == [{"date": "2026-01-01", "count": 1, "likes": "2", "replies": None, "reposts": "0"}]
    assert result["correlations"] == []
    assert result["clusters"] == {"status": "insufficient_data", "silhouette": None, "selectedK": None, "items": []}
    assert any("Недостаточно" in warning for warning in result["warnings"])
    json.dumps(result, allow_nan=False)


def test_exact_permutation_known_result_and_ties():
    rho, p = spearman_pair([1, 2, 3, 4, 5], [1, 2, 3, 4, 5], 42)
    assert rho == pytest.approx(1)
    assert p == pytest.approx(2 / 120)
    x, y = [0, 0, 1, 2, 3], [4, 1, 1, 2, 3]
    a, b = rankdata(x), rankdata(y)
    expected_rho = np.corrcoef(a, b)[0, 1]
    expected_p = sum(abs(np.corrcoef(a, perm)[0, 1]) >= abs(expected_rho) - 1e-12 for perm in permutations(b)) / 120
    rho, p = spearman_pair(x, y, 42)
    assert rho == pytest.approx(expected_rho)
    assert p == pytest.approx(expected_p)


def test_daily_totals_crossing_javascript_safe_range_remain_exact_strings(payload):
    template = payload["posts"][0]
    payload["posts"] = [dict(template, id="a", likes=9007199254740991), dict(template, id="b", likes=2)]
    result = compute(AnalysisRequest.model_validate(payload))
    assert result["activity"][0]["likes"] == "9007199254740993"


def test_bh_known_unsorted_values():
    assert adjust_bh([0.04, 0.001, 0.03, 0.2]) == pytest.approx([0.0533333333333, 0.004, 0.0533333333333, 0.2])


def test_monte_carlo_is_reproducible_and_positive():
    a = spearman_pair(list(range(20)), list(range(20)), 42)
    assert a == spearman_pair(list(range(20)), list(range(20)), 42)
    assert a[0] == pytest.approx(1)
    assert 0 < a[1] < 0.01


def test_correlations_pairwise_missing_and_constant(payload):
    template = payload["posts"][0]
    payload["posts"] = [dict(template, id=str(i), text="a" * (i + 1), likes=i, hashtags=None if i == 0 else ["tag"] * i, publishedAt=f"2026-01-01T{i:02}:00:00Z") for i in range(6)]
    payload["posts"][1]["replies"] = 3
    result = compute(AnalysisRequest.model_validate(payload))
    correlations = {(item["feature"], item["metric"]): item for item in result["correlations"]}
    assert correlations[("hashtagCount", "likes")]["n"] == 5
    assert correlations[("textLength", "likes")]["rho"] == pytest.approx(1)
    assert correlations[("textLength", "likes")]["significant"] is True
    assert not any(metric in {"replies", "reposts"} for feature, metric in correlations)


def test_multilingual_clustering_selects_meaningful_partition(payload):
    # Three exact topics make the expected optimum unambiguous. These are not research data.
    texts = ["космос планета звезда"] * 3 + ["кухня рецепт суп"] * 3 + ["music guitar song"] * 3
    payload["posts"] = [dict(payload["posts"][0], id=str(i), text=text, likes=None if i < 3 else 3) for i, text in enumerate(texts)]
    request = AnalysisRequest.model_validate(payload)
    result = compute(request)
    assert result == compute(request)
    clusters = result["clusters"]
    assert clusters["status"] == "available"
    assert clusters["selectedK"] == 3
    assert clusters["silhouette"] > 0.4
    assert sum(item["size"] for item in clusters["items"]) == 9
    assert any("космос" in item["terms"] and item["averageLikes"] is None for item in clusters["items"])


@pytest.mark.parametrize("texts", [[""] * 5, ["!!! 1"] * 5, ["одинаковый текст"] * 5, ["one", "two", "three", "four"]])
def test_unusable_texts_do_not_invent_clusters(payload, texts):
    payload["posts"] = [dict(payload["posts"][0], id=str(i), text=text) for i, text in enumerate(texts)]
    assert compute(AnalysisRequest.model_validate(payload))["clusters"]["status"] == "insufficient_data"


def test_health_public_and_analyze_authenticated(client, payload, monkeypatch):
    assert client.get("/health").json() == {"status": "UP"}
    assert client.post("/analyze", json=payload).status_code == 401
    assert client.post("/analyze", json=payload, headers={"X-Analytics-Token": "wrong"}).status_code == 401
    assert post(client, payload).status_code == 200
    monkeypatch.delenv("ANALYTICS_TOKEN")
    assert post(client, payload).status_code == 503
    monkeypatch.setenv("ANALYTICS_TOKEN", "short")
    assert post(client, payload).status_code == 503


@pytest.mark.parametrize("field,value", [("likes", True), ("likes", -1), ("likes", 9007199254740992), ("likes", "2"), ("publishedAt", "2026-01-01T00:00:00"), ("text", "a" * 50001), ("hashtags", ["a"] * 101), ("id", "")])
def test_invalid_post_rejected(client, payload, field, value):
    payload["posts"][0][field] = value
    response = post(client, payload)
    assert response.status_code == 422
    assert "Example text" not in response.text


@pytest.mark.parametrize("mutation", ["extra", "duplicate", "empty", "too_many", "wrong_period", "unordered_period", "bool_clusters", "wrong_version", "bool_version", "naive_period", "too_much_text"])
def test_invalid_request_rejected(client, payload, mutation):
    if mutation == "extra":
        payload["source"]["unexpected"] = "secret"
    elif mutation == "duplicate":
        payload["posts"] *= 2
    elif mutation == "empty":
        payload["posts"] = []
    elif mutation == "too_many":
        payload["posts"] = [dict(payload["posts"][0], id=str(i)) for i in range(1001)]
    elif mutation == "wrong_period":
        payload["period"]["to"] = payload["posts"][0]["publishedAt"]
    elif mutation == "unordered_period":
        payload["period"] = {"from": "2027-01-01T00:00:00Z", "to": "2026-01-01T00:00:00Z"}
    elif mutation == "bool_clusters":
        payload["parameters"]["maxClusters"] = True
    elif mutation == "wrong_version":
        payload["schemaVersion"] = 2
    elif mutation == "bool_version":
        payload["schemaVersion"] = True
    elif mutation == "naive_period":
        payload["period"]["from"] = "2026-01-01T00:00:00"
    elif mutation == "too_much_text":
        payload["posts"] = [dict(payload["posts"][0], id=str(i), text="a" * 50000) for i in range(41)]
    assert post(client, payload).status_code == 422


def test_request_body_size_limit_applies_without_content_length(client):
    response = client.post("/analyze", content=iter([b" " * (3 * 1024 * 1024), b" " * (3 * 1024 * 1024)]), headers={"X-Analytics-Token": "x" * 32, "Content-Type": "application/json"})
    assert response.status_code == 413


def test_utc_normalization_activity_and_safe_integer_totals(payload):
    payload["posts"] = [dict(payload["posts"][0], id="a", publishedAt="2026-01-02T00:30:00+03:00", likes=9007199254740991), dict(payload["posts"][0], id="b", publishedAt="2026-01-03T10:00:00Z", likes=9007199254740991)]
    result = compute(AnalysisRequest.model_validate(payload))
    assert result["sample"]["from"] == "2026-01-01T21:30:00Z"
    assert result["overview"]["postsPerDay"] == pytest.approx(2 / 3)
    assert result["overview"]["metrics"]["likes"]["total"] == "18014398509481982"
    assert result["activity"][0]["date"] == "2026-01-01"


def test_large_sample_asymptotic_spearman_matches_reference():
    from scipy.stats import spearmanr
    x = list(range(501))
    y = [i % 7 for i in x]
    rho, p_value = spearman_pair(x, y, 42)
    expected = spearmanr(x, y)
    assert rho == pytest.approx(expected.statistic)
    assert p_value == pytest.approx(expected.pvalue)


def test_partial_empty_text_all_missing_metrics(payload):
    payload["source"]["partial"] = True
    payload["posts"][0].update(text="", hashtags=None, likes=None, reposts=None)
    result = compute(AnalysisRequest.model_validate(payload))
    assert result["sample"]["partial"] is True
    assert result["sample"]["textCount"] == 0
    assert result["overview"]["averageTextLength"] == 0
    assert result["activity"][0]["likes"] is None
    assert result["overview"]["metrics"]["likes"]["mean"] is None
    assert any("неполный" in warning for warning in result["warnings"])


@pytest.mark.parametrize("body", [b"{invalid", b"\xff", b"[1, 2]", b"null"])
def test_invalid_json_and_encoding_are_safe_validation_errors(client, body):
    response = client.post("/analyze", content=body, headers={"X-Analytics-Token": "x" * 32, "Content-Type": "application/json"})
    assert response.status_code == 422


def test_deeply_nested_json_is_rejected(client):
    body = b"[" * 2000 + b"0" + b"]" * 2000
    response = client.post("/analyze", content=body, headers={"X-Analytics-Token": "x" * 32, "Content-Type": "application/json"})
    assert response.status_code == 422


def test_zero_vector_texts_are_excluded_from_usable_count(payload):
    texts = ["music guitar"] * 2 + ["кухня суп"] * 2 + ["!", "?", "7", "", "    "]
    payload["posts"] = [dict(payload["posts"][0], id=str(i), text=text) for i, text in enumerate(texts)]
    assert compute(AnalysisRequest.model_validate(payload))["clusters"]["status"] == "insufficient_data"


def test_maximum_valid_post_and_character_boundaries(client, payload):
    payload["posts"] = [dict(payload["posts"][0], id=str(i), text="я" * 2000) for i in range(1000)]
    response = post(client, payload)
    assert response.status_code == 200
    result = response.json()
    assert result["sample"]["count"] == 1000
    assert result["overview"]["averageTextLength"] == 2000
    json.dumps(result, allow_nan=False)


def test_missing_required_fields_and_bool_flags_rejected(client, payload):
    del payload["posts"][0]["replies"]
    assert post(client, payload).status_code == 422
    payload["posts"][0]["replies"] = None
    payload["source"]["partial"] = 1
    assert post(client, payload).status_code == 422


def test_unicode_length_counts_codepoints_not_encoded_bytes(payload):
    payload["posts"][0]["text"] = "я😊"
    result = compute(AnalysisRequest.model_validate(payload))
    assert result["overview"]["averageTextLength"] == 2


def test_excessively_large_json_integer_is_validation_error(client):
    body = b'{"schemaVersion":' + b"9" * 5000 + b"}"
    response = client.post("/analyze", content=body, headers={"X-Analytics-Token": "x" * 32, "Content-Type": "application/json"})
    assert response.status_code == 422


def test_wrong_media_type_rejected(client, payload):
    response = client.post("/analyze", content=json.dumps(payload), headers={"X-Analytics-Token": "x" * 32, "Content-Type": "text/plain"})
    assert response.status_code == 422
