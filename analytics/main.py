"""Private bounded computation API. Tokens and request bodies are never logged."""
import json
import os
import secrets
from threading import Lock

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from analysis import compute
from models import AnalysisRequest

MAX_BODY = 5 * 1024 * 1024
compute_lock = Lock()


class InternalBoundary:
    def __init__(self, app):
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http" or scope["path"] != "/analyze":
            await self.app(scope, receive, send)
            return
        headers = dict(scope["headers"])
        token = os.environ.get("ANALYTICS_TOKEN", "")
        if len(token) < 32:
            await JSONResponse({"detail": "Analytics authentication is not configured"}, status_code=503)(scope, receive, send)
            return
        supplied = headers.get(b"x-analytics-token", b"")
        if not secrets.compare_digest(supplied, token.encode("utf-8")):
            await JSONResponse({"detail": "Unauthorized"}, status_code=401)(scope, receive, send)
            return
        content_type = headers.get(b"content-type", b"").split(b";", 1)[0].strip().lower()
        if content_type != b"application/json":
            await JSONResponse({"detail": "application/json required"}, status_code=422)(scope, receive, send)
            return
        body = bytearray()
        while True:
            message = await receive()
            if message["type"] == "http.disconnect":
                return
            body.extend(message.get("body", b""))
            if len(body) > MAX_BODY:
                await JSONResponse({"detail": "Request body exceeds 5 MiB"}, status_code=413)(scope, receive, send)
                return
            if not message.get("more_body", False):
                break
        try:
            # Normalize all parser failures to the contract's 422, including
            # Python's huge-integer/depth guard (FastAPI otherwise returns 400).
            json.loads(body.decode("utf-8"))
        except (ValueError, RecursionError):
            await JSONResponse({"detail": "Invalid UTF-8 JSON"}, status_code=422)(scope, receive, send)
            return

        async def bounded_receive():
            return {"type": "http.request", "body": bytes(body), "more_body": False}

        await self.app(scope, bounded_receive, send)


app = FastAPI(title="Сервис анализа цифровой активности", docs_url=None, redoc_url=None, openapi_url=None)
app.add_middleware(InternalBoundary)


@app.exception_handler(RequestValidationError)
async def invalid_request(request: Request, error: RequestValidationError):
    # Pydantic's default details include input text. Return locations/types only.
    return JSONResponse(status_code=422, content={"detail": [{"loc": list(item["loc"]), "type": item["type"]} for item in error.errors()]})


@app.get("/health")
async def health() -> dict[str, str]:
    return {"status": "UP"}


@app.post("/analyze")
def analyze(payload: AnalysisRequest) -> dict:
    with compute_lock:
        return compute(payload)
