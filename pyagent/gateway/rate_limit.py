"""网关令牌桶限流与限流日志闸门。

- fail-fast 非阻塞令牌桶（容量 10、5/s 可配置）
- `/api/agent`、`/api/graph`、`/api/runtime` 三前缀共享同一桶；`/api/rdmp` 与运维接口豁免
- 限流拒绝逐次 WARN 日志，同秒超过上限只计数并补 `.summary` 汇总行
"""

from __future__ import annotations

import logging
import threading
import time

logger = logging.getLogger("pyagent.gateway")

LIMITED_PREFIXES: tuple[str, ...] = ("/api/agent", "/api/graph", "/api/runtime")
DEFAULT_REJECTED_MESSAGE = "请求过于频繁，请稍后再试"


def matched_limit_prefix(path: str) -> str | None:
    """返回命中的受限前缀（如 `/api/agent`）；不命中返回 None。"""
    if not path:
        return None
    for prefix in LIMITED_PREFIXES:
        if path == prefix or path.startswith(prefix + "/"):
            return prefix
    return None


class TokenBucket:
    """线程安全的非阻塞令牌桶（fail-fast，不等待）。"""

    def __init__(self, capacity: int, refill_per_second: float, *, clock=time.monotonic) -> None:
        self.capacity = max(1, int(capacity))
        self.refill_per_second = max(0.0, float(refill_per_second))
        self._clock = clock
        self._tokens = float(self.capacity)
        self._last = self._clock()
        self._lock = threading.Lock()

    def try_acquire(self, tokens: float = 1.0) -> bool:
        with self._lock:
            now = self._clock()
            elapsed = max(0.0, now - self._last)
            self._last = now
            self._tokens = min(float(self.capacity), self._tokens + elapsed * self.refill_per_second)
            if self._tokens >= tokens:
                self._tokens -= tokens
                return True
            return False

    def available(self) -> float:
        with self._lock:
            return self._tokens

    def reset(self) -> None:
        with self._lock:
            self._tokens = float(self.capacity)
            self._last = self._clock()


class RateLimitLogger:
    """限流拒绝日志：逐次 WARN + 每秒闸门 + `.summary` 补记。

    `max_per_second == 0` 表示不限条数（不产生 summary）。
    """

    def __init__(self, max_per_second: int = 20, *, clock=time.time) -> None:
        self.max_per_second = max(0, int(max_per_second))
        self._clock = clock
        self._lock = threading.Lock()
        self._second: int | None = None
        self._emitted = 0
        self._suppressed = 0
        self._total = 0

    def record(
        self,
        *,
        rule: str,
        key: str,
        client_ip: str,
        method: str,
        path: str,
        status: int = 429,
        code: int = 4290,
    ) -> None:
        now = self._clock()
        current = int(now)
        with self._lock:
            self._roll_locked(current)
            self._total += 1
            if self.max_per_second == 0 or self._emitted < self.max_per_second:
                self._emitted += 1
                logger.warning(
                    "gateway.rate-limit.rejected rule=%s key=%s clientIp=%s method=%s path=%s status=%s code=%s",
                    rule,
                    key,
                    client_ip,
                    method,
                    path,
                    status,
                    code,
                )
                return
            self._suppressed += 1

    def _roll_locked(self, current_second: int) -> None:
        if self._second is None:
            self._second = current_second
            self._emitted = 0
            self._suppressed = 0
            return
        if current_second != self._second:
            self._flush_summary_locked()
            self._second = current_second
            self._emitted = 0
            self._suppressed = 0

    def _flush_summary_locked(self) -> None:
        if self._suppressed > 0:
            logger.warning(
                "gateway.rate-limit.rejected.summary suppressed=%s count=%s",
                self._suppressed,
                self._total,
            )
            self._suppressed = 0

    def flush_if_elapsed(self, now: float | None = None) -> None:
        """秒切换时补记上一秒的 summary（由后台 ticker 或下一次拒绝触发）。"""
        with self._lock:
            current = int(self._clock() if now is None else now)
            if self._second is not None and current != self._second:
                self._flush_summary_locked()
                self._second = current
                self._emitted = 0

    def force_flush(self) -> None:
        """立即补记当前秒已抑制的汇总行（测试/进程退出时使用）。"""
        with self._lock:
            self._flush_summary_locked()
