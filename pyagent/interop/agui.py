"""AG-UI 事件流：POST /agui（SSE）。

帧类型：RUN_STARTED / REASONING_MESSAGE_* + CUSTOM(phase) / TOOL_CALL_* / TEXT_MESSAGE_* /
RUN_FINISHED / RUN_ERROR；写确认通过 RUN_FINISHED.outcome.interrupts[]，恢复用同 threadId 的 resume[]。
"""

from __future__ import annotations

import asyncio
import json
import logging
import uuid
from typing import Any

from fastapi import APIRouter, Request
from fastapi.responses import StreamingResponse

from pyagent.runtime.chat import ChatService
from pyagent.runtime.streaming import split_answer_chunks
from pyagent.tracing import current_trace_id, current_user_id, get_header

logger = logging.getLogger("pyagent.agui")

router = APIRouter()

WRITE_TOOLS = ["rdmp_requirement_create", "rdmp_requirement_approve"]


def _frame(
    type_: str,
    thread_id: str,
    run_id: str,
    *,
    message_id: str | None = None,
    delta: str | None = None,
    name: str | None = None,
    value: dict[str, Any] | None = None,
    outcome: dict[str, Any] | None = None,
) -> dict[str, Any]:
    return {
        "type": type_,
        "threadId": thread_id,
        "runId": run_id,
        "messageId": message_id,
        "delta": delta,
        "name": name,
        "value": value,
        "outcome": outcome,
    }


def _sse(frame: dict[str, Any]) -> str:
    data = json.dumps(frame, ensure_ascii=False, separators=(",", ":"))
    return f"event: {frame['type']}\ndata: {data}\n\n"


def _thinking_frames(thread_id: str, run_id: str, seq: int, phase: str, summary: str) -> list[dict[str, Any]]:
    message_id = f"reasoning-{seq}"
    return [
        _frame("REASONING_MESSAGE_START", thread_id, run_id, message_id=message_id),
        _frame("REASONING_MESSAGE_CONTENT", thread_id, run_id, message_id=message_id, delta=summary),
        _frame("REASONING_MESSAGE_END", thread_id, run_id, message_id=message_id),
        _frame("CUSTOM", thread_id, run_id, name="phase", value={"phase": phase, "seq": seq}),
    ]


def _has_interrupt(reply: dict[str, Any]) -> bool:
    reason = str(reply.get("degradeReason") or "")
    if "授权" in reason:
        return True
    clarification = reply.get("clarification")
    if reply.get("status") == "NEEDS_CLARIFICATION" and isinstance(clarification, dict):
        return "授权" in str(clarification.get("prompt") or "")
    return False


def _reply_frames(thread_id: str, run_id: str, reply: dict[str, Any], trace: str) -> list[dict[str, Any]]:
    message_id = f"msg-{run_id}"
    text = str(reply.get("text") or "")
    frames: list[dict[str, Any]] = [
        _frame("TOOL_CALL_START", thread_id, run_id, message_id=message_id),
        _frame("TOOL_CALL_END", thread_id, run_id, message_id=message_id),
        _frame("TEXT_MESSAGE_START", thread_id, run_id, message_id=message_id),
    ]
    for delta in split_answer_chunks(text):
        frames.append(_frame("TEXT_MESSAGE_CONTENT", thread_id, run_id, message_id=message_id, delta=delta))
    frames.append(_frame("TEXT_MESSAGE_END", thread_id, run_id, message_id=message_id))
    interrupted = _has_interrupt(reply)
    outcome: dict[str, Any] = {
        "status": "interrupted" if interrupted else ("failed" if reply.get("degraded") else "completed"),
        "traceId": trace,
    }
    if interrupted:
        interrupt_id = f"{thread_id}-write-confirm"
        outcome["interrupts"] = [
            {
                "interruptId": interrupt_id,
                "phase": "confirm_write",
                "prompt": text,
                "options": ["APPROVE", "REJECT"],
            }
        ]
        outcome["resume"] = [{"interruptId": interrupt_id, "decision": "", "opinion": ""}]
    else:
        outcome["interrupts"] = []
    frames.append(_frame("RUN_FINISHED", thread_id, run_id, outcome=outcome))
    return frames


@router.post("/agui")
async def agui_stream(request: Request) -> StreamingResponse:
    state = request.app.state.pyagent
    try:
        body = await request.json()
    except Exception:
        body = {}
    if not isinstance(body, dict):
        body = {}
    thread_id = str(body.get("threadId") or "").strip() or f"thread-{uuid.uuid4()}"
    run_id = str(body.get("runId") or "").strip() or f"run-{uuid.uuid4()}"
    message = body.get("message") if isinstance(body.get("message"), str) else ""
    resume = body.get("resume") if isinstance(body.get("resume"), list) else []
    trace = current_trace_id()
    if not trace or trace == "-":
        trace = str(uuid.uuid4())
    headers = request.scope.get("headers") or []
    user_header = get_header(headers, "x-user-id")
    task_header = get_header(headers, "x-task-id")
    user_id = (user_header or "").strip() or current_user_id() or "anonymous"
    task_id = (task_header or "").strip() or run_id

    async def event_stream():
        queue: asyncio.Queue = asyncio.Queue()
        loop = asyncio.get_running_loop()
        yield _sse(_frame("RUN_STARTED", thread_id, run_id))

        first_decision = ""
        if resume and isinstance(resume[0], dict):
            first_decision = str(resume[0].get("decision") or "").strip()
        if resume and first_decision.upper() == "REJECT":
            reply_data = {
                "text": "已取消本次操作，未写入任何数据",
                "status": "DEGRADED",
                "degraded": True,
                "degradeReason": "用户驳回",
                "clarification": None,
            }
        else:
            allowed = list(WRITE_TOOLS) if resume else []
            service = ChatService(state)

            def on_step(phase: str, summary: str) -> None:
                try:
                    loop.call_soon_threadsafe(queue.put_nowait, ("step", (phase, summary)))
                except Exception:
                    pass

            async def worker() -> None:
                try:
                    data = await asyncio.to_thread(
                        service.handle_turn,
                        user_id=user_id,
                        session_id=thread_id,
                        input_text=message,
                        allowed_tools=allowed,
                        max_iterations=None,
                        task_id=task_id,
                        trace_id=trace,
                        on_step=on_step,
                    )
                    await queue.put(("done", data))
                except Exception as exc:
                    logger.warning("AG-UI 事件流处理异常 threadId=%s traceId=%s", thread_id, trace)
                    await queue.put(("error", str(getattr(exc, "message", "") or "问答服务暂不可用，请稍后重试")))

            task = asyncio.create_task(worker())
            seq = 0
            reply_data = None
            while True:
                kind, payload = await queue.get()
                if kind == "step":
                    seq += 1
                    phase, summary = payload
                    for frame in _thinking_frames(thread_id, run_id, seq, phase, summary):
                        yield _sse(frame)
                    continue
                if kind == "done":
                    reply_data = payload
                    break
                # error
                import json as _json

                error_frame = _frame(
                    "RUN_ERROR",
                    thread_id,
                    run_id,
                    delta="问答服务暂不可用，请稍后重试",
                    outcome={"traceId": trace},
                )
                yield _sse(error_frame)
                try:
                    await task
                except Exception:
                    pass
                return
            try:
                await task
            except Exception:
                pass

        if reply_data is None:
            reply_data = {"text": "", "status": "DEGRADED", "degraded": True, "degradeReason": "平台暂时不可用"}
        for frame in _reply_frames(thread_id, run_id, reply_data, trace):
            yield _sse(frame)

    return StreamingResponse(
        event_stream(),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"},
    )
