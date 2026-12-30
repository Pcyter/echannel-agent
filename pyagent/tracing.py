"""traceId / userId / taskId 上下文与 ASGI trace 中间件。"""

from __future__ import annotations

import contextvars
import uuid

trace_id_var: contextvars.ContextVar[str | None] = contextvars.ContextVar("trace_id", default=None)
user_id_var: contextvars.ContextVar[str | None] = contextvars.ContextVar("user_id", default=None)
task_id_var: contextvars.ContextVar[str | None] = contextvars.ContextVar("task_id", default=None)


def new_gateway_trace_id() -> str:
    """网关侧 32 位无横线十六进制 UUID（对齐 Java gateway）。"""
    return uuid.uuid4().hex


def new_trace_id() -> str:
    """逻辑服务侧带横线 UUID（对齐 Java 各服务 TraceIdFilter）。"""
    return str(uuid.uuid4())


def current_trace_id() -> str:
    return trace_id_var.get() or "-"


def current_user_id() -> str:
    return user_id_var.get() or "anonymous"


def current_task_id() -> str | None:
    return task_id_var.get()


def trace_id_for_outbound() -> str:
    """出站调用携带的 traceId：无入站标识时用统一占位值 `-`。"""
    value = trace_id_var.get()
    return value if value else "-"


def outbound_trace_headers(*, include_user: bool = False, include_task: bool = False) -> dict[str, str]:
    headers = {"X-Trace-Id": trace_id_for_outbound()}
    if include_user:
        headers["X-User-Id"] = current_user_id()
    if include_task:
        task = task_id_var.get()
        if task:
            headers["X-Task-Id"] = task
    return headers


def get_header(headers: list[tuple[bytes, bytes]] | None, name: str) -> str | None:
    key = name.lower().encode("latin-1")
    for raw_name, raw_value in headers or []:
        if raw_name.lower() == key:
            try:
                return raw_value.decode("latin-1")
            except Exception:
                return None
    return None


def with_header(headers: list[tuple[bytes, bytes]] | None, name: str, value: str) -> list[tuple[bytes, bytes]]:
    """返回替换/追加指定请求头后的 header 列表。"""
    key = name.lower().encode("latin-1")
    kept = [(k, v) for (k, v) in (headers or []) if k.lower() != key]
    kept.append((key, value.encode("latin-1")))
    return kept


class TraceMiddleware:
    """为 HTTP 请求建立 trace / 用户 / 任务上下文，并回写 X-Trace-Id 响应头。

    缺少 X-Trace-Id 时：网关用 32 位无横线 UUID，逻辑服务用带横线 UUID。
    `X-User-Id` 只透传不生成（缺省语义由 `current_user_id()` 的 `anonymous` 兜底）。
    """

    def __init__(self, app, *, hex_trace: bool = False) -> None:
        self.app = app
        self.hex_trace = hex_trace

    async def __call__(self, scope, receive, send):
        if scope.get("type") != "http":
            await self.app(scope, receive, send)
            return
        headers = scope.get("headers") or []
        trace = get_header(headers, "x-trace-id")
        user = get_header(headers, "x-user-id")
        task = get_header(headers, "x-task-id")
        existing_trace = trace_id_var.get()
        if not trace:
            trace = existing_trace or (new_gateway_trace_id() if self.hex_trace else new_trace_id())
        tokens: list[tuple[contextvars.ContextVar, contextvars.Token]] = [(trace_id_var, trace_id_var.set(trace))]
        if user:
            tokens.append((user_id_var, user_id_var.set(user)))
        if task:
            tokens.append((task_id_var, task_id_var.set(task)))

        async def send_with_trace(message):
            if message["type"] == "http.response.start":
                message_headers = [(k, v) for (k, v) in (message.get("headers") or []) if k.lower() != b"x-trace-id"]
                message_headers.append((b"x-trace-id", trace.encode("latin-1")))
                message = {**message, "headers": message_headers}
            await send(message)

        try:
            await self.app(scope, receive, send_with_trace)
        finally:
            for var, token in reversed(tokens):
                var.reset(token)
