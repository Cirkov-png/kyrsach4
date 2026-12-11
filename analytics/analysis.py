"""Bounded, deterministic statistics. See docs/analytics-methods.md for assumptions."""
from collections import defaultdict
from itertools import islice, permutations
from math import factorial
from statistics import median
import unicodedata

import numpy as np
from scipy.stats import rankdata, spearmanr
from sklearn.cluster import KMeans
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.metrics import silhouette_score
from threadpoolctl import threadpool_limits

from models import AnalysisRequest

METRICS = ("likes", "replies", "reposts")
PERMUTATIONS = 9999


def adjust_bh(p_values: list[float]) -> list[float]:
    """Benjamini-Hochberg adjusted values in the original hypothesis order."""
    if not p_values:
        return []
    order = np.argsort(p_values, kind="stable")
    adjusted = np.asarray(p_values)[order] * len(p_values) / np.arange(1, len(p_values) + 1)
    adjusted = np.minimum(1.0, np.minimum.accumulate(adjusted[::-1])[::-1])
    result = np.empty(len(p_values))
    result[order] = adjusted
    return result.tolist()


def spearman_pair(x: list[int], y: list[int], seed: int) -> tuple[float, float]:
    """Call only with >=5 nonconstant, complete observations."""
    a, b = rankdata(x).astype(float), rankdata(y).astype(float)
    a -= a.mean()
    b -= b.mean()
    a /= np.linalg.norm(a)
    b /= np.linalg.norm(b)
    rho = float(np.clip(np.dot(a, b), -1.0, 1.0))
    n = len(a)
    if n > 500:
        return rho, float(spearmanr(x, y).pvalue)
    extreme = 0
    if n <= 8:
        iterator = permutations(b)
        while batch := list(islice(iterator, 512)):
            values = np.asarray(batch) @ a
            extreme += int(np.count_nonzero(np.abs(values) >= abs(rho) - 1e-12))
        p_value = extreme / factorial(n)
    else:
        rng = np.random.default_rng(seed)
        for start in range(0, PERMUTATIONS, 256):
            size = min(256, PERMUTATIONS - start)
            batch = rng.permuted(np.broadcast_to(b, (size, n)), axis=1)
            values = batch @ a
            extreme += int(np.count_nonzero(np.abs(values) >= abs(rho) - 1e-12))
        p_value = (extreme + 1) / (PERMUTATIONS + 1)
    return rho, float(p_value)


def correlations(request: AnalysisRequest) -> list[dict]:
    features = {
        "textLength": lambda post: len(post.text),
        "hourUtc": lambda post: post.publishedAt.hour,
        "hashtagCount": lambda post: None if post.hashtags is None else len(post.hashtags),
    }
    result = []
    for name, feature in features.items():
        for metric in METRICS:
            pairs = [(feature(post), getattr(post, metric)) for post in request.posts]
            pairs = [(x, y) for x, y in pairs if x is not None and y is not None]
            if len(pairs) < 5:
                continue
            x, y = map(list, zip(*pairs))
            if len(set(x)) < 2 or len(set(y)) < 2:
                continue
            rho, p_value = spearman_pair(x, y, request.parameters.seed)
            result.append({"feature": name, "metric": metric, "n": len(pairs), "rho": rho, "pValue": p_value})
    for item, q_value in zip(result, adjust_bh([item["pValue"] for item in result])):
        item.update(qValue=q_value, significant=q_value <= 0.05)
    return result


def cluster_texts(request: AnalysisRequest) -> dict:
    insufficient = {"status": "insufficient_data", "silhouette": None, "selectedK": None, "items": []}
    posts = [post for post in request.posts if post.text.strip()]
    if len(posts) < 5:
        return insufficient
    vectorizer = TfidfVectorizer(
        preprocessor=lambda text: unicodedata.normalize("NFKC", text).lower(),
        token_pattern=r"(?u)\b[^\W\d_]{2,}\b", lowercase=False,
        max_features=10000, sublinear_tf=True, smooth_idf=True, norm="l2",
    )
    try:
        matrix = vectorizer.fit_transform([post.text for post in posts])
    except ValueError:  # no vocabulary after tokenization is an expected insufficient-data state
        return insufficient
    usable = np.asarray(matrix.getnnz(axis=1)).ravel() > 0
    posts = [post for post, keep in zip(posts, usable) if keep]
    matrix = matrix[usable].tocsr()
    n = matrix.shape[0]
    if n < 5:
        return insufficient
    distinct = len({(tuple(matrix[i].indices), tuple(matrix[i].data)) for i in range(n)})
    upper = min(request.parameters.maxClusters, n - 1, distinct)
    if upper < 2:
        return insufficient
    selected = None
    best_score = -float("inf")
    for k in range(2, upper + 1):
        model = KMeans(n_clusters=k, random_state=request.parameters.seed, n_init=20, max_iter=300, algorithm="lloyd")
        labels = model.fit_predict(matrix)
        if len(set(labels)) != k:
            continue
        score = float(silhouette_score(matrix, labels, metric="euclidean"))
        if np.isfinite(score) and score > best_score + 1e-12:
            selected = (model, labels, k)
            best_score = score
    if selected is None:
        return insufficient
    model, labels, k = selected
    terms = vectorizer.get_feature_names_out()
    items = []
    ordered_labels = sorted(set(labels), key=lambda label: int(np.flatnonzero(labels == label)[0]))
    for index, label in enumerate(ordered_labels):
        members = [post for post, value in zip(posts, labels) if value == label]
        likes = [post.likes for post in members if post.likes is not None]
        weights = model.cluster_centers_[label]
        term_indices = sorted(range(len(terms)), key=lambda term: (-weights[term], terms[term]))
        top_terms = [str(terms[term]) for term in term_indices if weights[term] > 0][:6]
        items.append({"index": index, "size": len(members), "terms": top_terms, "averageLikes": sum(likes) / len(likes) if likes else None})
    return {"status": "available", "silhouette": best_score, "selectedK": k, "items": items}


def compute(request: AnalysisRequest) -> dict:
    posts = request.posts
    dates = [post.publishedAt for post in posts]
    first, last = min(dates), max(dates)
    lengths = [len(post.text) for post in posts]
    available = {metric: [getattr(post, metric) for post in posts if getattr(post, metric) is not None] for metric in METRICS}
    by_day = defaultdict(list)
    for post in posts:
        by_day[post.publishedAt.date().isoformat()].append(post)
    activity = []
    for day, members in sorted(by_day.items()):
        row = {"date": day, "count": len(members)}
        for metric in METRICS:
            values = [getattr(post, metric) for post in members if getattr(post, metric) is not None]
            row[metric] = str(sum(values)) if values else None
        activity.append(row)
    warnings = [
        "Корреляция не доказывает причинность; возраст публикаций, аудитория и неполная выборка могут влиять на отклики.",
        "Пропуски исключаются попарно; null не равен нулю. Час UTC (0–23) анализируется как линейный, а не циклический признак.",
        "Спирмен: минимум 5 наблюдений; постоянные пары пропущены. p: полный перебор при n≤8, 9999 перестановок при n≤500, асимптотика при n>500; BH по всем допустимым парам, q≤0.05.",
        f"TF-IDF: Unicode NFKC, нижний регистр, слова из ≥2 букв, без лемматизации/стоп-слов, словарь ≤10000, L2; KMeans n_init=20, seed={request.parameters.seed}; выбор k по евклидову силуэту. Слова описывают тексты, а не личность.",
        "Дневные суммы включают только доступные счётчики; частота рассчитана по календарным дням UTC от первой до последней наблюдаемой публикации.",
    ]
    if request.source.datasetKind == "synthetic":
        warnings.append("Искусственные данные: только техническая проверка; научные выводы по ним недопустимы.")
    if request.source.partial:
        warnings.append("Источник неполный: результаты относятся только к переданной выборке.")
    if any(len(values) < len(posts) for values in available.values()):
        warnings.append("Некоторые показатели отклика отсутствуют; доступность указана для каждой метрики.")
    if len(posts) < 5:
        warnings.append("Недостаточно наблюдений для оценки взаимосвязей.")
    # Single-thread BLAS avoids oversubscription and stabilizes repeated numerical work.
    with threadpool_limits(limits=1):
        pairs = correlations(request)
        clusters = cluster_texts(request)
    if not pairs and len(posts) >= 5:
        warnings.append("Нет допустимых пар: недостаточно полных наблюдений либо значения постоянны.")
    if clusters["status"] == "insufficient_data":
        warnings.append("Кластеризация недоступна: требуется ≥5 пригодных текстов, непустой словарь и различающиеся векторы с допустимым разбиением.")
    return {
        "schemaVersion": 1, "algorithmVersion": "1.0", "jobId": str(request.jobId),
        "sample": {"count": len(posts), "textCount": sum(bool(post.text.strip()) for post in posts), "metricsAvailable": {metric: len(values) for metric, values in available.items()}, "from": first.isoformat().replace("+00:00", "Z"), "to": last.isoformat().replace("+00:00", "Z"), "synthetic": request.source.datasetKind == "synthetic", "partial": request.source.partial},
        "overview": {"averageTextLength": sum(lengths) / len(lengths), "medianTextLength": float(median(lengths)), "postsPerDay": len(posts) / ((last.date() - first.date()).days + 1), "metrics": {metric: {"total": str(sum(values)), "available": len(values), "mean": sum(values) / len(values) if values else None} for metric, values in available.items()}},
        "activity": activity, "correlations": pairs, "clusters": clusters, "warnings": warnings,
    }
