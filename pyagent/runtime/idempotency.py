"""对话幂等缓存与并发互斥。"""

from __future__ import annotations

import copy
import threading
import time
from contextlib import contextmanager
from typing import Any, Iterator


class IdempotencyStore:
    """`(userId, sessionId, taskId)` → 首次结果（60 秒有效）。

    仅缓存非降级完成结果；`degraded=true` 不入缓存。
    """

    def __init__(self, ttl_seconds: float = 60.0, *, clock=time.time) -> None:
        self.ttl_seconds = float(ttl_seconds)
        self._clock = clock
        self._items: dict[str, tuple[float, dict[str, Any]]] = {}
        self._lock = threading.Lock()

    def get(self, key: str) -> dict[str, Any] | None:
        now = self._clock()
        with self._lock:
            entry = self._items.get(key)
            if entry is None:
                return None
            created_at, data = entry
            if now - created_at > self.ttl_seconds:
                self._items.pop(key, None)
                return None
            if data.get("degraded"):
                self._items.pop(key, None)
                return None
            return copy.deepcopy(data)

    def put(self, key: str, data: dict[str, Any]) -> None:
        if data.get("degraded"):
            return
        now = self._clock()
        with self._lock:
            if len(self._items) > 500:
                self._cleanup_locked(now)
            self._items[key] = (now, copy.deepcopy(data))

    def _cleanup_locked(self, now: float) -> None:
        expired = [k for k, (ts, _) in self._items.items() if now - ts > self.ttl_seconds]
        for key in expired:
            self._items.pop(key, None)

    def clear(self) -> None:
        with self._lock:
            self._items.clear()


class KeyedLocks:
    """按 key 串行化的进程内互斥锁（用于同会话并发轮次与同任务号互斥）。"""

    def __init__(self) -> None:
        self._locks: dict[Any, threading.Lock] = {}
        self._guard = threading.Lock()

    def lock_for(self, key: Any) -> threading.Lock:
        with self._guard:
            lock = self._locks.get(key)
            if lock is None:
                lock = threading.Lock()
                self._locks[key] = lock
            return lock

    @contextmanager
    def hold(self, key: Any) -> Iterator[None]:
        lock = self.lock_for(key)
        lock.acquire()
        try:
            yield
        finally:
            lock.release()
