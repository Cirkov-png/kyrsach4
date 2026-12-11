"""Run the built image offline and non-root; send only marked synthetic data.

Usage from repository root:
  analytics/.venv/Scripts/python analytics/tests/container_smoke.py
No port is published. A generated service secret exists only in child process memory.
"""
import json
import os
from pathlib import Path
import secrets
import subprocess
import time
from uuid import uuid4


CHECK = r'''
import json, os, sys, urllib.request, urllib.error
payload = json.load(sys.stdin)
base = "http://127.0.0.1:8000"
assert os.getuid() == 10001
with urllib.request.urlopen(base + "/health", timeout=3) as response:
    assert json.load(response) == {"status": "UP"}
data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
request = urllib.request.Request(base + "/analyze", data=data, headers={"Content-Type": "application/json"})
try:
    urllib.request.urlopen(request, timeout=5)
    raise AssertionError("Unauthenticated analysis unexpectedly accepted")
except urllib.error.HTTPError as error:
    assert error.code == 401
request.add_header("X-Analytics-Token", os.environ["ANALYTICS_TOKEN"])
with urllib.request.urlopen(request, timeout=30) as response:
    result = json.load(response)
assert result["sample"]["synthetic"] is True
assert result["sample"]["count"] == 9
assert result["clusters"]["selectedK"] == 3
assert sum(item["size"] for item in result["clusters"]["items"]) == 9
json.dumps(result, allow_nan=False)
print(json.dumps({"health": "UP", "unauthenticatedStatus": 401, "authenticatedStatus": 200, "synthetic": True, "count": 9, "selectedK": 3, "uid": os.getuid()}))
'''


def main():
    name = "kyrsach4-analytics-smoke-" + uuid4().hex[:8]
    token = secrets.token_urlsafe(32)
    env = dict(os.environ, ANALYTICS_TOKEN=token)
    payload = (Path(__file__).parent / "fixtures" / "synthetic-request.json").read_bytes()
    subprocess.run(["docker", "run", "--rm", "-d", "--name", name, "--network", "none", "-e", "ANALYTICS_TOKEN", "kyrsach4-analytics:completion"], env=env, check=True, capture_output=True)
    try:
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            state = subprocess.run(["docker", "inspect", "--format", "{{.State.Health.Status}}", name], check=True, capture_output=True, text=True).stdout.strip()
            if state == "healthy":
                break
            if state == "unhealthy":
                raise RuntimeError("Container healthcheck failed")
            time.sleep(1)
        else:
            raise RuntimeError("Timed out waiting for healthcheck")
        result = subprocess.run(["docker", "exec", "-i", name, "python", "-c", CHECK], input=payload, check=True, capture_output=True)
        captured = subprocess.run(["docker", "logs", name], check=True, capture_output=True)
        logs = captured.stdout + captured.stderr
        assert token.encode() not in logs
        assert "космос планета звезда".encode() not in logs
        print(result.stdout.decode().strip())
        print(json.dumps({"network": "none", "dockerHealth": state, "payloadAndTokenAbsentFromLogs": True}))
    finally:
        subprocess.run(["docker", "stop", "--time", "3", name], check=True, capture_output=True)


if __name__ == "__main__":
    main()
