"""进程内共享状态（单进程双端口共用）。"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any

from pyagent.config import Settings
from pyagent.gateway.rate_limit import RateLimitLogger, TokenBucket


@dataclass
class AppState:
    settings: Settings
    rate_bucket: TokenBucket | None = None
    rate_logger: RateLimitLogger | None = None
    session_store: Any = None
    history_store: Any = None
    idempotency_store: Any = None
    keyed_locks: Any = None
    model_gateway: Any = None
    graph_runtime: Any = None
    a2a_task_store: Any = None


def build_state(settings: Settings) -> AppState:
    from pyagent.interop.a2a_store import A2aTaskStore
    from pyagent.runtime.idempotency import IdempotencyStore, KeyedLocks
    from pyagent.runtime.model_gateway import GuardedModelGateway
    from pyagent.session.history import build_history_store
    from pyagent.session.store import build_session_store

    state = AppState(settings=settings)
    state.session_store = build_session_store(settings)
    state.history_store = build_history_store(settings)
    state.idempotency_store = IdempotencyStore()
    state.keyed_locks = KeyedLocks()
    state.model_gateway = GuardedModelGateway(settings)
    state.a2a_task_store = A2aTaskStore(settings.a2a_task_store_dir)
    return state
