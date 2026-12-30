"""pyagent 主入口：单进程双端口（9080 网关 + 9081 内部直连）。"""

from __future__ import annotations

import asyncio
import logging
import time

import uvicorn
from fastapi import APIRouter, FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException

from pyagent.config import Settings, get_settings
from pyagent.errors import (
    CODE_BAD_REQUEST,
    CODE_HTTP_NOT_FOUND,
    CODE_METHOD_NOT_ALLOWED,
    CODE_NOT_FOUND,
    CODE_UNEXPECTED,
    CODE_VALIDATION,
    NOT_FOUND_MESSAGE,
    UNEXPECTED_MESSAGE,
    BizError,
    api_fail,
    api_ok,
)
from pyagent.gateway.gateway_app import GatewayApp
from pyagent.gateway.rate_limit import RateLimitLogger, TokenBucket
from pyagent.logging_setup import log_event, setup_logging
from pyagent.state import AppState, build_state
from pyagent.tool_registry import get_tool_specs, tool_catalog
from pyagent.tracing import TraceMiddleware, current_user_id

logger = logging.getLogger("pyagent.main")

_INTERNAL_PREFIXES = ("agent", "rdmp", "graph", "runtime")

_FIELD_LABELS = {
    "sessionId": "会话标识",
    "input": "问题内容",
    "maxRounds": "最大思考轮次",
    "allowedTools": "已授权的操作",
    "title": "标题",
    "description": "描述",
    "reviewer": "审批人",
    "priority": "优先级",
    "type": "类型",
    "version": "版本号",
    "id": "需求标识",
    "reqCode": "需求编号",
    "webhook": "回调",
}

_STATUS_MESSAGES = {
    400: "请求参数不合法，请检查后重试。",
    401: "请先登录。",
    403: "无权执行该操作。",
    404: NOT_FOUND_MESSAGE,
    405: "方法不允许",
    413: "请求内容过大。",
    429: "请求过于频繁，请稍后再试",
}


class InternalPrefixMiddleware:
    """9081 直连入口：接受带前缀路径并按 StripPrefix=2 语义剥离，不限流、不做网关 CORS。"""

    def __init__(self, app) -> None:
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope.get("type") == "http":
            path = scope.get("path") or ""
            parts = path.split("/", 3)
            if len(parts) >= 3 and parts[1] == "api" and parts[2] in _INTERNAL_PREFIXES:
                rest = parts[3] if len(parts) == 4 else ""
                new_path = "/" + rest if rest else "/"
                scope = dict(scope)
                scope["path"] = new_path
                scope["raw_path"] = new_path.encode("utf-8")
                scope["pyagent_prefix"] = parts[2]
        await self.app(scope, receive, send)


async def biz_exception_handler(request: Request, exc: BizError) -> JSONResponse:
    log_event(
        logger,
        "request.rejected",
        logging.WARNING,
        code=exc.code,
        method=request.method,
        path=request.url.path,
        operator=current_user_id(),
        reason=exc.message,
    )
    return api_fail(exc.code, exc.message, http_status=exc.http_status, data=exc.data)


def _validation_detail(request: Request, exc: RequestValidationError) -> tuple[int, str]:
    errors = exc.errors()
    first = errors[0] if errors else {}
    loc_raw = list(first.get("loc", []) or [])
    loc = [str(x) for x in loc_raw if x not in ("body", "query", "path", "header")]
    field = loc[-1] if loc else "请求参数"
    err_type = str(first.get("type", ""))
    is_rdmp = request.url.path.startswith("/api/v1/requirements") or request.url.path.startswith("/api/v1/dicts")
    if field == "input" and err_type in ("string_too_long", "too_long"):
        return CODE_BAD_REQUEST, "请求还需要调整：问题内容：不得超过 20000 字符"
    if err_type == "missing":
        if is_rdmp:
            return CODE_VALIDATION, f"参数缺失：{field}"
        return CODE_BAD_REQUEST, f"请求还需要调整：{_FIELD_LABELS.get(field, field)} 不能为空"
    if is_rdmp or "path" in loc_raw:
        code = CODE_VALIDATION if is_rdmp else CODE_BAD_REQUEST
        return code, f"参数格式不正确：{field} 应为合法值"
    label = _FIELD_LABELS.get(field, field)
    return CODE_BAD_REQUEST, f"请求还需要调整：{label} 参数不合法，请检查后重试。"


async def validation_exception_handler(request: Request, exc: RequestValidationError) -> JSONResponse:
    code, message = _validation_detail(request, exc)
    log_event(
        logger,
        "request.invalid",
        logging.WARNING,
        code=code,
        method=request.method,
        path=request.url.path,
        operator=current_user_id(),
        detail=message,
    )
    return api_fail(code, message, http_status=400)


async def http_exception_handler(request: Request, exc: StarletteHTTPException) -> JSONResponse:
    status = int(getattr(exc, "status_code", 500) or 500)
    if status == 404:
        return api_fail(CODE_HTTP_NOT_FOUND, NOT_FOUND_MESSAGE, http_status=404)
    if status == 405:
        return api_fail(CODE_METHOD_NOT_ALLOWED, "方法不允许", http_status=405)
    detail = getattr(exc, "detail", None)
    if isinstance(detail, str) and detail.strip() and any("\u4e00" <= ch <= "\u9fa5" for ch in detail):
        message = detail
    else:
        message = _STATUS_MESSAGES.get(status, "请求失败，请稍后重试。")
    code = status if status in (400, 404, 405, 429, 500, 503) else CODE_BAD_REQUEST
    return api_fail(code, message, http_status=status)


async def unhandled_exception_handler(request: Request, exc: Exception) -> JSONResponse:
    logger.error(
        "request.failed code=500 method=%s path=%s operator=%s",
        request.method,
        request.url.path,
        current_user_id(),
        exc_info=exc,
    )
    return api_fail(CODE_UNEXPECTED, UNEXPECTED_MESSAGE, http_status=500)


def _redis_ping(settings: Settings) -> bool:
    try:
        import redis

        client = redis.Redis.from_url(
            settings.redis_url, protocol=2, socket_connect_timeout=0.5, socket_timeout=0.5
        )
        try:
            return bool(client.ping())
        finally:
            try:
                client.close()
            except Exception:
                pass
    except Exception:
        return False


def create_internal_app(settings: Settings, state: AppState) -> FastAPI:
    app = FastAPI(title="echannel-agent", version="0.1.0", docs_url=None, redoc_url=None, openapi_url=None)
    app.state.pyagent = state

    app.add_exception_handler(BizError, biz_exception_handler)
    app.add_exception_handler(RequestValidationError, validation_exception_handler)
    app.add_exception_handler(StarletteHTTPException, http_exception_handler)
    app.add_exception_handler(Exception, unhandled_exception_handler)

    router = APIRouter()

    @router.get("/actuator/health")
    def actuator_health() -> JSONResponse:
        from pyagent.rdmp.db import ping_db

        if ping_db(settings):
            return JSONResponse(status_code=200, content={"status": "UP"})
        return JSONResponse(status_code=503, content={"status": "DOWN"})

    @router.get("/health")
    def health() -> JSONResponse:
        from pyagent.rdmp.db import ping_db

        db_ok = ping_db(settings)
        redis_ok = _redis_ping(settings)
        payload = {
            "status": "up" if db_ok else "down",
            "dependencies": {
                "db": "up" if db_ok else "down",
                "redis": "up" if redis_ok else "down",
            },
        }
        return JSONResponse(status_code=200 if db_ok else 503, content=payload)

    @router.get("/api/v1/admin/health/summary")
    def admin_summary() -> JSONResponse:
        data = {
            "env": settings.env,
            "modelProvider": settings.model_provider,
            "sessionStore": settings.session_store,
            "toolCount": len(get_tool_specs()),
            "guardDefaultClass": settings.guard_default_class,
        }
        return api_ok(data)

    @router.get("/api/v1/admin/tools")
    def admin_tools() -> JSONResponse:
        return api_ok(tool_catalog())

    app.include_router(router)

    from pyagent.rdmp.router import router as rdmp_router

    app.include_router(rdmp_router)

    from pyagent.runtime.router import router as chat_router
    from pyagent.session.router import router as conversation_router
    from pyagent.graph.router import router as workflow_router

    app.include_router(chat_router)
    app.include_router(conversation_router)
    app.include_router(workflow_router)

    from pyagent.interop.a2a import router as a2a_router
    from pyagent.interop.agui import router as agui_router

    app.include_router(a2a_router)
    app.include_router(agui_router)

    app.add_middleware(InternalPrefixMiddleware)
    app.add_middleware(TraceMiddleware, hex_trace=False)
    return app


def build_apps(
    settings: Settings | None = None,
    state: AppState | None = None,
) -> tuple[GatewayApp, FastAPI, AppState]:
    current = settings or get_settings()
    app_state = state or build_state(current)
    internal = create_internal_app(current, app_state)
    bucket = TokenBucket(current.rate_limit_capacity, current.rate_limit_refill_per_second)
    rate_logger = RateLimitLogger(current.rate_limit_log_max_per_second)
    app_state.rate_bucket = bucket
    app_state.rate_logger = rate_logger
    gateway = GatewayApp(internal, bucket=bucket, rate_logger=rate_logger)
    return gateway, internal, app_state


def print_startup_report(settings: Settings, cost_ms: int) -> None:
    if not settings.startup_report_enabled:
        return
    name = "echannel-agent"
    profiles = settings.profiles
    port = settings.gateway_port
    banner = "\n".join(
        [
            "+" + "-" * 60 + "+",
            f"|  {name} 启动成功 (Started in {cost_ms / 1000:.1f}s)",
            f"|  Profile : {profiles}",
            f"|  Port    : {port}",
            "+" + "-" * 60 + "+",
        ]
    )
    try:
        print(banner, flush=True)
    except Exception:
        pass
    logger.info("service.started name=%s port=%s profiles=%s costMs=%s", name, port, profiles, cost_ms)


async def _rate_limit_flush_loop(rate_logger: RateLimitLogger) -> None:
    try:
        while True:
            await asyncio.sleep(0.25)
            rate_logger.flush_if_elapsed()
    except asyncio.CancelledError:
        rate_logger.force_flush()
        raise


async def serve(settings: Settings | None = None) -> None:
    settings = settings or get_settings()
    gateway_app, internal_app, state = build_apps(settings)
    gateway_config = uvicorn.Config(
        gateway_app,
        host="0.0.0.0",
        port=settings.gateway_port,
        log_level="warning",
        access_log=False,
        log_config=None,
    )
    internal_config = uvicorn.Config(
        internal_app,
        host="0.0.0.0",
        port=settings.internal_port,
        log_level="warning",
        access_log=False,
        log_config=None,
    )
    servers = [uvicorn.Server(gateway_config), uvicorn.Server(internal_config)]
    started_at = time.perf_counter()
    tasks = [asyncio.create_task(server.serve()) for server in servers]
    ticker = asyncio.create_task(_rate_limit_flush_loop(state.rate_logger)) if state.rate_logger else None
    try:
        while not all(server.started for server in servers):
            done = [task for task in tasks if task.done()]
            if done:
                for task in done:
                    task.result()
                raise RuntimeError("uvicorn 启动失败")
            await asyncio.sleep(0.05)
        cost_ms = max(0, int((time.perf_counter() - started_at) * 1000))
        print_startup_report(settings, cost_ms)
        await asyncio.gather(*tasks)
    finally:
        if ticker is not None:
            ticker.cancel()
            try:
                await ticker
            except asyncio.CancelledError:
                pass


def main() -> None:
    settings = get_settings()
    setup_logging()
    try:
        asyncio.run(serve(settings))
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
