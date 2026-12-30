"""会话状态存储（SessionStore）：槽位/对话窗口，默认内存，Redis 可选。

键（Redis，兼容 Java）：`{prefix}:session:{userId}:{sessionId}`；TTL 120 分钟、保留最近 20 轮。
"""

from __future__ import annotations

import json
import logging
import threading
import time
from dataclasses import asdict, dataclass, field
from typing import Any

from pyagent.config import Settings

logger = logging.getLogger("pyagent.session")

SESSION_VERSION = 2


@dataclass
class SessionData:
    user_id: str
    session_id: str
    created_at: float
    updated_at: float
    turns: list[dict[str, Any]] = field(default_factory=list)
    slots: dict[str, dict[str, dict[str, Any]]] = field(default_factory=dict)
    intent: str | None = None
    pending_turn: dict[str, Any] | None = None
    clarification: dict[str, Any] | None = None
    version: int = SESSION_VERSION

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> "SessionData":
        return cls(
            user_id=str(data.get("user_id") or data.get("userId") or ""),
            session_id=str(data.get("session_id") or data.get("sessionId") or ""),
            created_at=float(data.get("created_at") or data.get("createdAt") or time.time()),
            updated_at=float(data.get("updated_at") or data.get("updatedAt") or time.time()),
            turns=list(data.get("turns") or []),
            slots=dict(data.get("slots") or {}),
            intent=data.get("intent"),
            pending_turn=data.get("pending_turn"),
            clarification=data.get("clarification"),
            version=int(data.get("version") or SESSION_VERSION),
        )


class MemorySessionStore:
    kind = "memory"

    def __init__(self, settings: Settings) -> None:
        self.ttl_seconds = max(1, int(settings.session_ttl_minutes)) * 60
        self.keep_last = max(1, int(settings.session_keep_last))
        self._items: dict[tuple[str, str], SessionData] = {}
        self._lock = threading.Lock()

    def _expired(self, data: SessionData, now: float) -> bool:
        return now - float(data.updated_at) > self.ttl_seconds

    def get(self, user_id: str, session_id: str) -> SessionData | None:
        now = time.time()
        key = (user_id, session_id)
        with self._lock:
            data = self._items.get(key)
            if data is None:
                return None
            if self._expired(data, now):
                self._items.pop(key, None)
                return None
            return data

    def save(self, data: SessionData) -> None:
        data.updated_at = time.time()
        data.version = SESSION_VERSION
        if len(data.turns) > self.keep_last:
            data.turns = data.turns[-self.keep_last :]
        with self._lock:
            self._items[(data.user_id, data.session_id)] = data

    def delete(self, user_id: str, session_id: str) -> None:
        with self._lock:
            self._items.pop((user_id, session_id), None)


class RedisSessionStore:
    kind = "redis"

    def __init__(self, settings: Settings) -> None:
        self.settings = settings
        self.prefix = (settings.redis_key_prefix or "nxch:agent").rstrip(":")
        self.ttl_seconds = max(1, int(settings.session_ttl_minutes)) * 60
        self.keep_last = max(1, int(settings.session_keep_last))
        self._client: Any = None
        self._lock = threading.Lock()

    def _client_or_raise(self) -> Any:
        with self._lock:
            if self._client is None:
                import redis

                self._client = redis.Redis.from_url(
                    self.settings.redis_url,
                    decode_responses=True,
                    protocol=2,
                    socket_connect_timeout=1.0,
                    socket_timeout=1.0,
                )
            return self._client

    def _key(self, user_id: str, session_id: str) -> str:
        return f"{self.prefix}:session:{user_id}:{session_id}"

    def get(self, user_id: str, session_id: str) -> SessionData | None:
        try:
            raw = self._client_or_raise().get(self._key(user_id, session_id))
        except Exception:
            logger.warning("session.redis.get 失败 user=%s session=%s", user_id, session_id)
            return None
        if not raw:
            return None
        try:
            payload = json.loads(raw)
            if not isinstance(payload, dict):
                return None
            payload.setdefault("user_id", user_id)
            payload.setdefault("session_id", session_id)
            return SessionData.from_dict(payload)
        except Exception:
            return None

    def save(self, data: SessionData) -> None:
        data.updated_at = time.time()
        data.version = SESSION_VERSION
        if len(data.turns) > self.keep_last:
            data.turns = data.turns[-self.keep_last :]
        try:
            self._client_or_raise().setex(
                self._key(data.user_id, data.session_id),
                self.ttl_seconds,
                json.dumps(data.to_dict(), ensure_ascii=False),
            )
        except Exception:
            logger.warning("session.redis.save 失败 user=%s session=%s", data.user_id, data.session_id)

    def delete(self, user_id: str, session_id: str) -> None:
        try:
            self._client_or_raise().delete(self._key(user_id, session_id))
        except Exception:
            pass


def build_session_store(settings: Settings) -> MemorySessionStore | RedisSessionStore:
    if (settings.session_store or "memory").strip().lower() == "redis":
        return RedisSessionStore(settings)
    return MemorySessionStore(settings)
