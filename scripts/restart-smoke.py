"""Verify recovery of an actual interrupted RUNNING job in this local Compose.

Run only after other tests: temporarily pauses Python and kills/restarts Java.
Container labels and original running state are checked before any mutation.
Credentials exist in memory only; the disposable account is deleted afterward.
"""

import argparse
import json
from pathlib import Path
import secrets
import subprocess
import time
import urllib.request
from uuid import UUID, uuid4

ROOT = Path(__file__).resolve().parents[1]
BASE = "http://127.0.0.1:18081"
BACKEND = "kyrsach4-backend-1"
ANALYTICS = "kyrsach4-analytics-1"


def docker(*args):
    return subprocess.run(
        ["docker", *args], check=True, capture_output=True, text=True, encoding="utf-8"
    ).stdout.strip()


def api(method, path, body=None, token=None):
    headers = {"Content-Type": "application/json", "X-Data-Authorized": "1"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    request = urllib.request.Request(BASE + path, data=data, headers=headers, method=method)
    with urllib.request.urlopen(request, timeout=5) as response:
        raw = response.read()
        return json.loads(raw) if raw else None


def wait_for(action, condition, seconds):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        try:
            value = action()
            if condition(value):
                return value
        except (OSError, ValueError):
            pass
        time.sleep(0.25)
    raise AssertionError("Expected state was not reached within timeout")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--allow-restart", action="store_true", required=True)
    parser.parse_args()
    for name in (BACKEND, ANALYTICS):
        state = json.loads(docker("inspect", name))[0]
        assert state["Config"]["Labels"]["com.docker.compose.project"] == "kyrsach4"
        assert state["State"]["Running"] and not state["State"]["Paused"]
        assert state["State"].get("Health", {}).get("Status") == "healthy"

    password = secrets.token_urlsafe(27)
    email = f"restart-{uuid4()}@example.test"
    token = None
    paused = False
    killed = False
    started = time.monotonic()
    try:
        token = api("POST", "/api/auth/register", {
            "email": email, "password": password, "displayName": "Искусственный тест восстановления"
        })["accessToken"]
        api("PUT", "/api/consents/DATA_ANALYSIS", {"granted": True}, token)
        archive = json.loads((ROOT / "docs/data/fixtures/archive.analysis.synthetic.json").read_text(encoding="utf-8"))
        source = api("POST", "/api/sources/import", archive, token)["source"]

        docker("pause", ANALYTICS)
        paused = True
        job = api("POST", "/api/analyses", {
            "sourceId": source["id"], "from": None, "to": None, "maxClusters": 5
        }, token)
        job_id = str(UUID(job["id"]))
        job_path = f"/api/analyses/{job_id}"
        running = wait_for(lambda: api("GET", job_path, token=token), lambda j: j["status"] == "RUNNING", 20)
        assert running["attempts"] == 1
        docker("kill", BACKEND)
        killed = True
        assert json.loads(docker("inspect", BACKEND))[0]["State"]["Running"] is False
        docker("unpause", ANALYTICS)
        paused = False
        docker("start", BACKEND)
        killed = False
        wait_for(lambda: api("GET", "/actuator/health"), lambda h: h["status"] == "UP", 90)
        result = wait_for(lambda: api("GET", job_path, token=token), lambda j: j["status"] in ("COMPLETED", "FAILED"), 150)
        assert result["status"] == "COMPLETED", result["status"]
        assert result["attempts"] == 2, result["attempts"]
        assert result["result"]["sample"]["count"] == 24
        count = docker("exec", "kyrsach4-postgres-1", "psql", "-U", "kyrsach4", "-d", "kyrsach4", "-tAc",
                       f"SELECT count(*) FROM analysis_results WHERE job_id='{job_id}'")
        assert count == "1", count
        evidence = {"test": "actual-backend-kill-and-lease-recovery", "synthetic": True,
                    "initialStatus": running["status"], "finalStatus": result["status"],
                    "attempts": result["attempts"], "resultRows": 1,
                    "sampleCount": 24, "durationSeconds": round(time.monotonic() - started, 2)}
        destination = ROOT / "output/verification/restart-smoke.json"
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(json.dumps(evidence, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(evidence))
    finally:
        restoration_errors = []
        # Attempt every restoration even if an earlier Docker operation failed.
        for needed, action in (
            (paused, lambda: docker("unpause", ANALYTICS)),
            (killed, lambda: docker("start", BACKEND)),
        ):
            if needed:
                try:
                    action()
                except Exception as error:
                    restoration_errors.append(type(error).__name__)
        if token:
            try:
                wait_for(lambda: api("GET", "/actuator/health"), lambda h: h["status"] == "UP", 90)
                api("DELETE", "/api/me", {"password": password}, token)
            except Exception as error:
                restoration_errors.append(type(error).__name__)
        if restoration_errors:
            raise RuntimeError("Local restoration/cleanup failed: " + ", ".join(restoration_errors))


if __name__ == "__main__":
    main()
