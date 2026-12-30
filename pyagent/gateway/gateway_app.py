"""网关 ASGI 应用：CORS、前缀路由（StripPrefix=2 语义）、限流、路由日志。

在 9080 端口运行。对 `/api/{agent,rdmp,graph,runtime}/**` 做剥前缀后
进程内转发给内部直连应用（9081 同一 ASGI 应用）；不产生真实网络跳转。
"""

from __future__ import annotations

import json
import logging
import re
import time

from pyagent.errors import NOT_FOUND_MESSAGE
from pyagent.gateway.rate_limit import RateLimitLogger, TokenBucket
from pyagent.logging_setup import log_event
from pyagent.tracing import (
    get_header,
    new_gateway_trace_id,
    task_id_var,
    trace_id_var,
    user_id_var,
    with_header,
)

logger = logging.getLogger("pyagent.gateway")

_ROUTE_RE = re.compile(r"^/api/(agent|rdmp|graph|runtime)(?:/(.*))?$")
_LIMITED_PREFIXES = {"agent", "graph", "runtime"}
_UPSTREAMS = {
    "agent": "http://localhost:9081/api/agent",
    "rdmp": "http://localhost:9081/api/rdmp",
    "graph": "http://localhost:9081/api/graph",
    "runtime": "http://localhost:9081/api/runtime",
}


class GatewayApp:
    """9080 网关入口。"""

    def __init__(
        self,
        inner,
        *,
        bucket: TokenBucket,
        rate_logger: RateLimitLogger,
    ) -> None:
        self.inner = inner
        self.bucket = bucket
        self.rate_logger = rate_logger

    async def __call__(self, scope, receive, send):
        if scope.get("type") != "http":
            await self.inner(scope, receive, send)
            return
        headers = scope.get("headers") or []
        trace = get_header(headers, "x-trace-id") or trace_id_var.get() or new_gateway_trace_id()
        user = get_header(headers, "x-user-id")
        task = get_header(headers, "x-task-id")
        origin = get_header(headers, "origin")
        tokens = [(trace_id_var, trace_id_var.set(trace))]
        if user:
            tokens.append((user_id_var, user_id_var.set(user)))
        if task:
            tokens.append((task_id_var, task_id_var.set(task)))
        try:
            await self._handle(scope, receive, send, trace=trace, origin=origin)
        finally:
            for var, token in reversed(tokens):
                var.reset(token)

    async def _handle(self, scope, receive, send, *, trace: str, origin: str | None) -> None:
        method = (scope.get("method") or "GET").upper()
        path = scope.get("path") or "/"
        cors = self._cors_headers(origin)

        if method == "OPTIONS":
            requested = get_header(scope.get("headers") or [], "access-control-request-headers") or "*"
            resp_headers = cors + [
                (b"access-control-allow-methods", b"GET, POST, PUT, PATCH, DELETE, OPTIONS"),
                (b"access-control-allow-headers", requested.encode("latin-1")),
                (b"content-length", b"0"),
                (b"x-trace-id", trace.encode("latin-1")),
            ]
            await send({"type": "http.response.start", "status": 200, "headers": resp_headers})
            await send({"type": "http.response.body", "body": b""})
            return

        match = _ROUTE_RE.match(path)
        if path.startswith("/api/") and not match:
            log_event(logger, "gateway.route.miss", logging.WARNING, method=method, path=path)
            payload = {"code": 404, "message": NOT_FOUND_MESSAGE, "data": None, "traceId": trace}
            await self._send_json(send, 404, payload, cors, trace)
            return

        prefix: str | None = None
        new_path = path
        if match:
            prefix = match.group(1)
            rest = match.group(2) or ""
            new_path = "/" + rest if rest else "/"
            if prefix in _LIMITED_PREFIXES and not self.bucket.try_acquire():
                self.rate_logger.record(
                    rule="rate-limit",
                    key=f"/api/{prefix}",
                    client_ip=self._client_ip(scope),
                    method=method,
                    path=path,
                )
                payload = {"code": 4290, "message": "请求过于频繁，请稍后再试", "traceId": trace}
                await self._send_json(send, 429, payload, cors, trace)
                return

        forward_scope = dict(scope)
        forward_scope["path"] = new_path
        forward_scope["raw_path"] = new_path.encode("utf-8")
        forward_scope["headers"] = with_header(scope.get("headers") or [], "x-trace-id", trace)
        if prefix is not None:
            forward_scope["pyagent_prefix"] = prefix

        status_holder: dict[str, int | None] = {"status": None}

        async def wrapped_send(message):
            if message["type"] == "http.response.start":
                status_holder["status"] = message.get("status")
                headers = [
                    (k, v)
                    for (k, v) in (message.get("headers") or [])
                    if k.lower()
                    not in (
                        b"access-control-allow-origin",
                        b"access-control-allow-credentials",
                        b"access-control-expose-headers",
                    )
                ]
                headers.extend(cors)
                message = {**message, "headers": headers}
            await send(message)

        started = time.perf_counter()
        await self.inner(forward_scope, receive, wrapped_send)
        if match and prefix is not None:
            status = status_holder["status"] or 0
            cost_ms = max(0, int((time.perf_counter() - started) * 1000))
            level = logging.INFO if status < 400 else (logging.WARNING if status < 500 else logging.ERROR)
            log_event(
                logger,
                "gateway.route",
                level,
                route=prefix,
                upstream=_UPSTREAMS[prefix],
                method=method,
                path=path,
                status=status,
                costMs=cost_ms,
            )

    @staticmethod
    def _cors_headers(origin: str | None) -> list[tuple[bytes, bytes]]:
        if not origin:
            return []
        return [
            (b"access-control-allow-origin", origin.encode("latin-1")),
            (b"vary", b"Origin"),
            (b"access-control-allow-credentials", b"true"),
            (b"access-control-expose-headers", b"X-Trace-Id"),
        ]

    @staticmethod
    def _client_ip(scope) -> str:
        client = scope.get("client")
        if isinstance(client, (list, tuple)) and client:
            return str(client[0])
        headers = scope.get("headers") or []
        forwarded = get_header(headers, "x-forwarded-for")
        if forwarded:
            return forwarded.split(",")[0].strip()
        return "unknown"

    @staticmethod
    async def _send_json(send, status: int, payload: dict, cors, trace: str) -> None:
        body = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        headers = [
            (b"content-type", b"application/json;charset=UTF-8"),
            (b"content-length", str(len(body)).encode("ascii")),
            (b"x-trace-id", trace.encode("latin-1")),
        ] + list(cors)
        await send({"type": "http.response.start", "status": status, "headers": headers})
        await send({"type": "http.response.body", "body": body})
