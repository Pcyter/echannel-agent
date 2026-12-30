"""对话 HTTP 路由：同步 /api/v1/chat 与流式 /api/v1/chat/stream。"""

from __future__ import annotations

import asyncio
import json
import logging
import time
from typing import Any

from fastapi import APIRouter, Request
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, ConfigDict

from pyagent.errors import BizError, api_ok
from pyagent.runtime.chat import ChatService
from pyagent.tracing import current_trace_id, current_user_id

logger = logging.getLogger("pyagent.chat")

router = APIRouter()


class ChatRequest(BaseModel):
    model_config = ConfigDict(extra="ignore")

    sessionId: str
    input: str
    allowedTools: list[str] | None = None
    maxRounds: int | None = None


def _service(request: Request) -> ChatService:
    return ChatService(request.app.state.pyagent)


def _sse(event: str, data: dict[str, Any]) -> str:
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False, separators=(',', ':'))}\n\n"


@router.post("/api/v1/chat")
def chat_sync(request: Request, req: ChatRequest) -> Any:
    service = _service(request)
    service.validate(req.sessionId, req.input)
    data = service.handle_turn(
        user_id=current_user_id(),
        session_id=req.sessionId,
        input_text=req.input,
        allowed_tools=req.allowedTools or [],
        max_iterations=req.maxRounds,
        task_id=request.headers.get("x-task-id"),
        trace_id=current_trace_id(),
    )
    return api_ok(data)


@router.post("/api/v1/chat/stream")
async def chat_stream(request: Request, req: ChatRequest) -> StreamingResponse:
    service = _service(request)
    service.validate(req.sessionId, req.input)
    user_id = current_user_id()
    trace_id = current_trace_id()
    task_id = request.headers.get("x-task-id")
    allowed_tools = list(req.allowedTools or [])
    max_rounds = req.maxRounds
    session_id = req.sessionId
    input_text = req.input

    async def event_stream():
        loop = asyncio.get_running_loop()
        queue: asyncio.Queue = asyncio.Queue()
        started = time.perf_counter()

        def on_step(phase: str, summary: str) -> None:
            try:
                loop.call_soon_threadsafe(queue.put_nowait, ("thinking", {"phase": phase, "summary": summary}))
            except Exception:
                pass

        def on_answer(delta: str) -> None:
            try:
                loop.call_soon_threadsafe(queue.put_nowait, ("answer", delta))
            except Exception as exc:  # noqa: BLE001 - 流式推送为旁路
                logger.debug("chat.answer 入队失败 type=%s", type(exc).__name__)

        async def worker() -> None:
            try:
                data = await asyncio.to_thread(
                    service.handle_turn,
                    user_id=user_id,
                    session_id=session_id,
                    input_text=input_text,
                    allowed_tools=allowed_tools,
                    max_iterations=max_rounds,
                    task_id=task_id,
                    trace_id=trace_id,
                    on_step=on_step,
                    on_answer=on_answer,
                )
                await queue.put(("result", data))
            except BizError as exc:
                await queue.put(("error", {"message": exc.message, "traceId": trace_id}))
            except Exception:
                logger.exception("chat.stream 未预期异常 session=%s", session_id)
                await queue.put(("error", {"message": "服务暂时不可用，请稍后重试。", "traceId": trace_id}))

        task = asyncio.create_task(worker())
        seq = 0
        while True:
            try:
                kind, payload = await asyncio.wait_for(queue.get(), timeout=15.0)
            except asyncio.TimeoutError:
                yield ": heartbeat\n\n"
                continue
            if kind == "thinking":
                seq += 1
                frame = {
                    "seq": seq,
                    "phase": payload["phase"],
                    "summary": payload["summary"],
                    "elapsedMs": int((time.perf_counter() - started) * 1000),
                }
                yield _sse("thinking", frame)
                continue
            if kind == "answer":
                yield _sse("answer", {"delta": payload})
                continue
            if kind == "result":
                yield _sse("result", payload)
                break
            yield _sse("error", payload)
            break
        try:
            await task
        except Exception:
            pass

    return StreamingResponse(
        event_stream(),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"},
    )
