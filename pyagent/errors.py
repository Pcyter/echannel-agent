"""统一响应信封、业务错误码与 HTTP 映射。"""

from __future__ import annotations

import logging
from typing import Any

from fastapi.responses import JSONResponse

from pyagent.tracing import current_trace_id

logger = logging.getLogger("pyagent.errors")

UNEXPECTED_MESSAGE = "服务暂时不可用，请稍后重试。"
NOT_FOUND_MESSAGE = "接口不存在或已下线。"
RDMP_NOT_FOUND_MESSAGE = "资源不存在"

# 业务错误码（1001–1010 对齐既有主规范；4290 限流；500 未预期异常）
CODE_OK = 0
CODE_NOT_FOUND = 1001
CODE_INVALID_TRANSITION = 1002
CODE_VERSION_CONFLICT = 1005
CODE_VALIDATION = 1006
CODE_TERMINAL_READONLY = 1007
CODE_NOT_REVIEWER = 1008
CODE_DICT_IN_USE = 1009
CODE_DICT_DUPLICATE = 1010
CODE_RATE_LIMITED = 4290
CODE_UNEXPECTED = 500
CODE_BAD_REQUEST = 400
CODE_HTTP_NOT_FOUND = 404
CODE_METHOD_NOT_ALLOWED = 405


def default_http_status(code: int) -> int:
    if code == CODE_NOT_FOUND:
        return 404
    if code == CODE_RATE_LIMITED:
        return 429
    if code in (400, 404, 405, 429, 500, 503):
        return code
    if 1000 <= code < 2000:
        return 400
    return 400


class BizError(Exception):
    """业务异常：携带稳定业务码与可读中文消息。"""

    def __init__(self, code: int, message: str, *, http_status: int | None = None, data: Any = None) -> None:
        super().__init__(message)
        self.code = int(code)
        self.message = message
        self.http_status = http_status or default_http_status(self.code)
        self.data = data


def envelope(code: int, message: str, data: Any = None, trace_id: str | None = None) -> dict[str, Any]:
    return {
        "code": code,
        "message": message,
        "data": data,
        "traceId": trace_id if trace_id is not None else current_trace_id(),
    }


def api_ok(data: Any = None, *, message: str = "ok") -> JSONResponse:
    return JSONResponse(content=envelope(CODE_OK, message, data), status_code=200)


def api_fail(
    code: int,
    message: str,
    *,
    http_status: int | None = None,
    data: Any = None,
) -> JSONResponse:
    status = http_status or default_http_status(code)
    return JSONResponse(content=envelope(code, message, data), status_code=status)


def rate_limited_response(message: str = "请求过于频繁，请稍后再试", trace_id: str | None = None) -> JSONResponse:
    """429 限流响应：固定 `{code, message, traceId}`（无 `data` 字段）。"""
    return JSONResponse(
        content={
            "code": CODE_RATE_LIMITED,
            "message": message,
            "traceId": trace_id if trace_id is not None else current_trace_id(),
        },
        status_code=429,
    )
