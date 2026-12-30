"""对话历史存储（ConversationHistoryStore）：默认 Redis（键格式兼容 Java），内存实现供单测/演示。

Redis 键（prefix 默认 `nxch:agent`）：
- `{prefix}:conv:idx:{userId}`  ZSET   member=sessionId, score=updatedAt(ms)
- `{prefix}:meta:{userId}`      HASH   field=sessionId → summary JSON
- `{prefix}:turn:{userId}:{sessionId}` LIST 每轮 JSON（ts/user/assistant）

保留策略：7 天 / 每用户 50 会话 / 每会话 50 轮 / 摘要 60 码点。持久化前脱敏。
"""

from __future__ import annotations

import json
import logging
import threading
import time
from typing import Any

from pyagent.config import Settings
from pyagent.runtime.guard.masker import mask_obj, mask_text

logger = logging.getLogger("pyagent.history")


class ConversationTitleError(ValueError):
    """会话标题非法（空或超长）。"""


def default_title_from_user_text(user_text: str) -> str:
    masked = mask_text(user_text or "")
    single = " ".join(masked.split())
    if not single:
        return "新会话"
    return single[:30]


def snippet_from_assistant(snapshot: dict[str, Any], length: int = 60) -> str:
    text = str(snapshot.get("text") or "")
    single = " ".join(text.split())
    return single[:length]


def mask_assistant_snapshot(snapshot: dict[str, Any]) -> dict[str, Any]:
    return mask_obj(snapshot)


class MemoryHistoryStore:
    kind = "memory"

    def __init__(self, settings: Settings) -> None:
        self.retention_seconds = max(0, int(settings.conversation_retention_days)) * 86400
        self.max_sessions = max(1, int(settings.conversation_max_sessions))
        self.max_turns = max(1, int(settings.conversation_max_turns))
        self.snippet_length = max(1, int(settings.conversation_snippet_length))
        self._meta: dict[tuple[str, str], dict[str, Any]] = {}
        self._turns: dict[tuple[str, str], list[dict[str, Any]]] = {}
        self._lock = threading.Lock()
        self._last_ts = 0

    def available(self) -> bool:
        return True

    def _expired(self, meta: dict[str, Any], now_ms: int) -> bool:
        return self.retention_seconds > 0 and now_ms - int(meta.get("updatedAt") or 0) > self.retention_seconds * 1000

    def append_turn(self, user_id: str, session_id: str, user_text: str, assistant_snapshot: dict[str, Any]) -> dict[str, Any]:
        masked_user = mask_text(user_text or "")
        masked_assistant = mask_assistant_snapshot(assistant_snapshot)
        with self._lock:
            now_ms = max(int(time.time() * 1000), self._last_ts + 1)
            self._last_ts = now_ms
            turn = {"ts": now_ms, "user": masked_user, "assistant": masked_assistant}
            key = (user_id, session_id)
            meta = self._meta.get(key)
            if meta is None:
                meta = {
                    "sessionId": session_id,
                    "title": default_title_from_user_text(masked_user),
                    "createdAt": now_ms,
                    "updatedAt": now_ms,
                    "turnCount": 0,
                    "lastSnippet": "",
                }
            turns = self._turns.setdefault(key, [])
            turns.append(turn)
            if len(turns) > self.max_turns:
                turns = turns[-self.max_turns :]
                self._turns[key] = turns
            meta["updatedAt"] = now_ms
            meta["turnCount"] = len(turns)
            meta["lastSnippet"] = snippet_from_assistant(masked_assistant, self.snippet_length)
            self._meta[key] = meta
            self._enforce_max_sessions(user_id)
            return dict(meta)

    def _enforce_max_sessions(self, user_id: str) -> None:
        items = [(key, meta) for key, meta in self._meta.items() if key[0] == user_id]
        while len(items) > self.max_sessions:
            items.sort(key=lambda pair: int(pair[1].get("updatedAt") or 0))
            oldest_key = items.pop(0)[0]
            self._meta.pop(oldest_key, None)
            self._turns.pop(oldest_key, None)

    def list_sessions(self, user_id: str, *, limit: int = 20, before: int | None = None) -> dict[str, Any]:
        now_ms = int(time.time() * 1000)
        with self._lock:
            items = [
                dict(meta)
                for (uid, _), meta in self._meta.items()
                if uid == user_id and not self._expired(meta, now_ms)
            ]
        items.sort(key=lambda item: int(item.get("updatedAt") or 0), reverse=True)
        if before is not None:
            items = [item for item in items if int(item.get("updatedAt") or 0) < int(before)]
        page = items[: max(1, min(int(limit or 20), 50))]
        next_before = int(page[-1]["updatedAt"]) if len(page) == max(1, min(int(limit or 20), 50)) and page else None
        return {"items": page, "available": True, "nextBefore": next_before}

    def get_detail(self, user_id: str, session_id: str) -> dict[str, Any] | None:
        now_ms = int(time.time() * 1000)
        with self._lock:
            key = (user_id, session_id)
            meta = self._meta.get(key)
            if meta is None or self._expired(meta, now_ms):
                return None
            turns = [dict(turn) for turn in self._turns.get(key, [])]
            return {
                "sessionId": session_id,
                "title": meta.get("title"),
                "createdAt": int(meta.get("createdAt") or 0),
                "updatedAt": int(meta.get("updatedAt") or 0),
                "turnCount": len(turns),
                "turns": turns,
            }

    def rename(self, user_id: str, session_id: str, title: str | None) -> dict[str, Any] | None:
        clean = (title or "").strip()
        if not clean:
            raise ConversationTitleError("标题不能为空")
        if len(clean) > 50:
            raise ConversationTitleError("标题长度不能超过 50 个字符")
        now_ms = int(time.time() * 1000)
        with self._lock:
            key = (user_id, session_id)
            meta = self._meta.get(key)
            if meta is None or self._expired(meta, now_ms):
                return None
            meta["title"] = clean
            return dict(meta)

    def delete(self, user_id: str, session_id: str) -> None:
        with self._lock:
            key = (user_id, session_id)
            existed = self._meta.pop(key, None) is not None
            self._turns.pop(key, None)
            if existed:
                logger.info("conversation.deleted user=%s session=%s", user_id, session_id)


class RedisHistoryStore:
    kind = "redis"

    def __init__(self, settings: Settings) -> None:
        self.settings = settings
        self.prefix = (settings.redis_key_prefix or "nxch:agent").rstrip(":")
        self.retention_seconds = max(0, int(settings.conversation_retention_days)) * 86400
        self.max_sessions = max(1, int(settings.conversation_max_sessions))
        self.max_turns = max(1, int(settings.conversation_max_turns))
        self.snippet_length = max(1, int(settings.conversation_snippet_length))
        self._client: Any = None
        self._lock = threading.Lock()
        self._ts_lock = threading.Lock()
        self._last_ts = 0

    def _redis(self) -> Any:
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

    def _next_ms(self) -> int:
        with self._ts_lock:
            now_ms = max(int(time.time() * 1000), self._last_ts + 1)
            self._last_ts = now_ms
            return now_ms

    def available(self) -> bool:
        try:
            return bool(self._redis().ping())
        except Exception:
            return False

    def _idx(self, user_id: str) -> str:
        return f"{self.prefix}:conv:idx:{user_id}"

    def _meta(self, user_id: str) -> str:
        return f"{self.prefix}:meta:{user_id}"

    def _turns(self, user_id: str, session_id: str) -> str:
        return f"{self.prefix}:turn:{user_id}:{session_id}"

    def _expired(self, meta: dict[str, Any], now_ms: int) -> bool:
        return self.retention_seconds > 0 and now_ms - int(meta.get("updatedAt") or 0) > self.retention_seconds * 1000

    def append_turn(self, user_id: str, session_id: str, user_text: str, assistant_snapshot: dict[str, Any]) -> dict[str, Any]:
        client = self._redis()
        now_ms = self._next_ms()
        masked_user = mask_text(user_text or "")
        masked_assistant = mask_assistant_snapshot(assistant_snapshot)
        turns_key = self._turns(user_id, session_id)
        meta_key = self._meta(user_id)
        idx_key = self._idx(user_id)
        raw_meta = client.hget(meta_key, session_id)
        if raw_meta:
            try:
                meta = json.loads(raw_meta)
            except Exception:
                meta = None
        else:
            meta = None
        if not isinstance(meta, dict):
            meta = {
                "sessionId": session_id,
                "title": default_title_from_user_text(masked_user),
                "createdAt": now_ms,
                "updatedAt": now_ms,
                "turnCount": 0,
                "lastSnippet": "",
            }
        turn = {"ts": now_ms, "user": masked_user, "assistant": masked_assistant}
        client.rpush(turns_key, json.dumps(turn, ensure_ascii=False))
        client.ltrim(turns_key, -self.max_turns, -1)
        turn_count = int(client.llen(turns_key))
        meta["updatedAt"] = now_ms
        meta["turnCount"] = turn_count
        meta["lastSnippet"] = snippet_from_assistant(masked_assistant, self.snippet_length)
        ttl = self.retention_seconds if self.retention_seconds > 0 else None
        client.hset(meta_key, session_id, json.dumps(meta, ensure_ascii=False))
        client.zadd(idx_key, {session_id: now_ms})
        if ttl:
            client.expire(turns_key, ttl)
            client.expire(meta_key, ttl)
            client.expire(idx_key, ttl)
        self._enforce_max_sessions(client, user_id)
        return meta

    def _enforce_max_sessions(self, client: Any, user_id: str) -> None:
        idx_key = self._idx(user_id)
        total = int(client.zcard(idx_key))
        if total <= self.max_sessions:
            return
        overflow = total - self.max_sessions
        oldest = client.zrange(idx_key, 0, overflow - 1)
        for session_id in oldest:
            client.zrem(idx_key, session_id)
            client.hdel(self._meta(user_id), session_id)
            client.delete(self._turns(user_id, session_id))

    def _clean_expired(self, client: Any, user_id: str) -> None:
        if self.retention_seconds <= 0:
            return
        cutoff_ms = int(time.time() * 1000) - self.retention_seconds * 1000
        idx_key = self._idx(user_id)
        expired = client.zrangebyscore(idx_key, "-inf", cutoff_ms)
        for session_id in expired:
            client.zrem(idx_key, session_id)
            client.hdel(self._meta(user_id), session_id)
            client.delete(self._turns(user_id, session_id))

    def list_sessions(self, user_id: str, *, limit: int = 20, before: int | None = None) -> dict[str, Any]:
        try:
            client = self._redis()
            self._clean_expired(client, user_id)
            limit = max(1, min(int(limit or 20), 50))
            idx_key = self._idx(user_id)
            max_score = int(before) - 1 if before is not None else "+inf"
            members = client.zrevrangebyscore(idx_key, max_score, "-inf", start=0, num=limit)
            items: list[dict[str, Any]] = []
            for session_id in members:
                raw = client.hget(self._meta(user_id), session_id)
                if not raw:
                    continue
                try:
                    meta = json.loads(raw)
                except Exception:
                    continue
                if isinstance(meta, dict):
                    items.append(meta)
            next_before = int(items[-1]["updatedAt"]) if len(items) == limit and items else None
            return {"items": items, "available": True, "nextBefore": next_before}
        except Exception:
            logger.warning("history.list 读取失败，降级为空列表 user=%s", user_id)
            return {"items": [], "available": False, "nextBefore": None}

    def get_detail(self, user_id: str, session_id: str) -> dict[str, Any] | None:
        try:
            client = self._redis()
        except Exception as exc:
            raise ConnectionError("history unavailable") from exc
        try:
            raw = client.hget(self._meta(user_id), session_id)
            if not raw:
                return None
            meta = json.loads(raw)
            if not isinstance(meta, dict):
                return None
            now_ms = int(time.time() * 1000)
            if self._expired(meta, now_ms):
                client.zrem(self._idx(user_id), session_id)
                client.hdel(self._meta(user_id), session_id)
                client.delete(self._turns(user_id, session_id))
                return None
            raw_turns = client.lrange(self._turns(user_id, session_id), 0, -1)
            turns: list[dict[str, Any]] = []
            for raw_turn in raw_turns:
                try:
                    parsed = json.loads(raw_turn)
                    if isinstance(parsed, dict):
                        turns.append(parsed)
                except Exception:
                    continue
            return {
                "sessionId": session_id,
                "title": meta.get("title"),
                "createdAt": int(meta.get("createdAt") or 0),
                "updatedAt": int(meta.get("updatedAt") or 0),
                "turnCount": len(turns),
                "turns": turns,
            }
        except ConnectionError:
            raise
        except Exception as exc:
            raise ConnectionError("history unavailable") from exc

    def rename(self, user_id: str, session_id: str, title: str | None) -> dict[str, Any] | None:
        clean = (title or "").strip()
        if not clean:
            raise ConversationTitleError("标题不能为空")
        if len(clean) > 50:
            raise ConversationTitleError("标题长度不能超过 50 个字符")
        client = self._redis()
        try:
            raw = client.hget(self._meta(user_id), session_id)
            if not raw:
                return None
            meta = json.loads(raw)
            meta["title"] = clean
            client.hset(self._meta(user_id), session_id, json.dumps(meta, ensure_ascii=False))
            return meta
        except Exception as exc:
            raise ConnectionError("history unavailable") from exc

    def delete(self, user_id: str, session_id: str) -> None:
        client = self._redis()
        try:
            client.zrem(self._idx(user_id), session_id)
            client.hdel(self._meta(user_id), session_id)
            client.delete(self._turns(user_id, session_id))
            logger.info("conversation.deleted user=%s session=%s", user_id, session_id)
        except Exception as exc:
            raise ConnectionError("history unavailable") from exc


def build_history_store(settings: Settings) -> MemoryHistoryStore | RedisHistoryStore:
    if (settings.conversation_store or "redis").strip().lower() == "memory":
        return MemoryHistoryStore(settings)
    return RedisHistoryStore(settings)


def prompt_history_from_detail(detail: dict[str, Any] | None, rounds: int) -> list[tuple[str, str]]:
    if not detail or not isinstance(detail.get("turns"), list):
        return []
    pairs: list[tuple[str, str]] = []
    for turn in detail["turns"][-max(1, rounds) :]:
        if not isinstance(turn, dict):
            continue
        user_text = str(turn.get("user") or "")
        assistant = turn.get("assistant") or {}
        assistant_text = str(assistant.get("text") or "") if isinstance(assistant, dict) else ""
        if user_text:
            pairs.append(("user", user_text))
        if assistant_text:
            pairs.append(("assistant", assistant_text))
    return pairs
