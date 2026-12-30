"""会话管理 REST 接口：/api/v1/conversations。"""

from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Request
from pydantic import BaseModel, ConfigDict

from pyagent.errors import BizError, api_ok
from pyagent.session.history import ConversationTitleError
from pyagent.tracing import current_user_id

router = APIRouter()

UNAVAILABLE_MESSAGE = "历史对话暂时无法加载，你的对话不受影响；可以稍后重试或新建会话。"


class RenameConversationRequest(BaseModel):
    model_config = ConfigDict(extra="ignore")

    title: str | None = None


def _store(request: Request) -> Any:
    return request.app.state.pyagent.history_store


@router.get("/api/v1/conversations")
def list_conversations(request: Request, limit: int = 20, before: int | None = None) -> Any:
    store = _store(request)
    data = store.list_sessions(current_user_id(), limit=limit, before=before)
    return api_ok(data)


@router.get("/api/v1/conversations/{session_id}")
def get_conversation(request: Request, session_id: str) -> Any:
    store = _store(request)
    try:
        detail = store.get_detail(current_user_id(), session_id)
    except ConnectionError:
        raise BizError(503, UNAVAILABLE_MESSAGE)
    if detail is None:
        raise BizError(404, "会话不存在")
    return api_ok(detail)


@router.patch("/api/v1/conversations/{session_id}")
def rename_conversation(request: Request, session_id: str, req: RenameConversationRequest) -> Any:
    store = _store(request)
    try:
        meta = store.rename(current_user_id(), session_id, req.title)
    except ConversationTitleError as exc:
        raise BizError(400, str(exc))
    except ConnectionError:
        raise BizError(503, UNAVAILABLE_MESSAGE)
    if meta is None:
        raise BizError(404, "会话不存在")
    try:
        detail = store.get_detail(current_user_id(), session_id)
    except Exception:
        detail = None
    return api_ok(
        detail
        or {
            "sessionId": session_id,
            "title": meta.get("title"),
            "createdAt": int(meta.get("createdAt") or 0),
            "updatedAt": int(meta.get("updatedAt") or 0),
            "turnCount": int(meta.get("turnCount") or 0),
            "turns": [],
        }
    )


@router.delete("/api/v1/conversations/{session_id}")
def delete_conversation(request: Request, session_id: str) -> Any:
    store = _store(request)
    try:
        store.delete(current_user_id(), session_id)
    except ConnectionError:
        raise BizError(503, UNAVAILABLE_MESSAGE)
    return api_ok(None)
