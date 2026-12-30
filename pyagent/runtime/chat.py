"""对话轮子编排：校验、幂等/并发、PendingTurn、Agent 调用、解构、会话/历史写入。"""

from __future__ import annotations

import logging
import time
import uuid
from typing import Any, Callable, Sequence

from pyagent.errors import CODE_BAD_REQUEST, BizError
from pyagent.runtime.agent import AgentOutcome, AgentRuntime
from pyagent.runtime.decomposition import decompose_query_result
from pyagent.runtime.guard import mask_obj, mask_text
from pyagent.runtime.model_gateway import UsageInfo
from pyagent.runtime.persona import filter_user_text
from pyagent.runtime.streaming import emit_answer_chunks
from pyagent.session.history import prompt_history_from_detail
from pyagent.session.store import SessionData
from pyagent.state import AppState
from pyagent.tool_registry import WRITE_TOOL_NAMES
from pyagent.tracing import current_trace_id, current_user_id

logger = logging.getLogger("pyagent.chat")

CONTINUE_WORDS = frozenset({"继续", "重试", "重试一下", "再试一次", "继续吧"})
CORRECTION_WORDS = frozenset({"重新来", "再来一次", "重来", "刚才那个不对"})

MAX_HISTORY_MESSAGE_CHARS = 4000
HISTORY_PROMPT_BYTE_BUDGET = 12000


def _cap_history_text(text: str, limit: int = MAX_HISTORY_MESSAGE_CHARS) -> str:
    return text if len(text) <= limit else text[:limit] + "…"


def _bounded_history_pairs(
    pairs: list[tuple[str, str]], budget_bytes: int = HISTORY_PROMPT_BYTE_BUDGET
) -> list[tuple[str, str]]:
    """按字节预算裁剪历史（保留最近消息），避免历史叠加上限触发 32KB 出网拦截。"""
    kept: list[tuple[str, str]] = []
    used = 0
    for role, text in reversed(pairs):
        capped = _cap_history_text(text)
        size = len(capped.encode("utf-8"))
        if used + size > budget_bytes:
            remaining = budget_bytes - used
            if remaining < 50:
                break
            capped = capped.encode("utf-8")[:remaining].decode("utf-8", errors="ignore")
            kept.append((role, capped))
            break
        kept.append((role, capped))
        used += size
    kept.reverse()
    return kept


class ChatService:
    def __init__(self, state: AppState) -> None:
        self.state = state
        self.settings = state.settings

    # ------------------------------------------------------------------ #
    # 输入校验
    # ------------------------------------------------------------------ #
    def validate(self, session_id: Any, input_text: Any) -> None:
        if not isinstance(session_id, str) or not session_id.strip():
            raise BizError(CODE_BAD_REQUEST, "请求还需要调整：会话标识：不能为空")
        if not isinstance(input_text, str) or not input_text.strip():
            raise BizError(CODE_BAD_REQUEST, "请求还需要调整：问题内容：不能为空")
        if len(input_text) > 20000:
            raise BizError(CODE_BAD_REQUEST, "请求还需要调整：问题内容：不得超过 20000 字符")

    # ------------------------------------------------------------------ #
    # 入口
    # ------------------------------------------------------------------ #
    def handle_turn(
        self,
        *,
        user_id: str | None = None,
        session_id: str,
        input_text: str,
        allowed_tools: Sequence[str] | None = None,
        max_iterations: int | None = None,
        task_id: str | None = None,
        trace_id: str | None = None,
        on_step: Callable[[str, str], None] | None = None,
        on_answer: Callable[[str], None] | None = None,
    ) -> dict[str, Any]:
        self.validate(session_id, input_text)
        user = user_id or current_user_id()
        trace = trace_id or current_trace_id()
        tools = [str(name) for name in (allowed_tools or [])]
        lock = self.state.keyed_locks.lock_for(("session", user, session_id))
        with lock:
            idem_key = f"{user}|{session_id}|{task_id}" if task_id else None
            if idem_key:
                cached = self.state.idempotency_store.get(idem_key)
                if cached is not None:
                    return cached
            data = self._run_turn(
                user_id=user,
                session_id=session_id,
                input_text=input_text,
                allowed_tools=tools,
                max_iterations=max_iterations,
                task_id=task_id,
                trace_id=trace,
                on_step=on_step,
                on_answer=on_answer,
            )
            if idem_key and not data.get("degraded"):
                self.state.idempotency_store.put(idem_key, data)
            return data

    # ------------------------------------------------------------------ #
    # 内部
    # ------------------------------------------------------------------ #
    def _load_session(self, user_id: str, session_id: str) -> SessionData:
        session = self.state.session_store.get(user_id, session_id)
        if session is not None:
            return session
        now = time.time()
        return SessionData(user_id=user_id, session_id=session_id, created_at=now, updated_at=now)

    def _run_turn(
        self,
        *,
        user_id: str,
        session_id: str,
        input_text: str,
        allowed_tools: list[str],
        max_iterations: int | None,
        task_id: str | None,
        trace_id: str,
        on_step: Callable[[str, str], None] | None,
        on_answer: Callable[[str], None] | None = None,
    ) -> dict[str, Any]:
        settings = self.settings
        state = self.state
        rounds = max(1, int(settings.dialogue_history_rounds or 10))
        session = self._load_session(user_id, session_id)

        history_pairs: list[tuple[str, str]] = []
        for turn in session.turns[-rounds:]:
            if not isinstance(turn, dict):
                continue
            user_text = turn.get("user")
            assistant = turn.get("assistant") or {}
            if user_text:
                history_pairs.append(("user", str(user_text)))
            if isinstance(assistant, dict) and assistant.get("text"):
                history_pairs.append(("assistant", str(assistant.get("text"))))
        if not history_pairs:
            try:
                detail = state.history_store.get_detail(user_id, session_id)
            except Exception:
                detail = None
            history_pairs = prompt_history_from_detail(detail, rounds)
        history_pairs = _bounded_history_pairs(history_pairs)

        pending = session.pending_turn if isinstance(session.pending_turn, dict) else None
        stripped = input_text.strip()
        effective_input = input_text
        replay_pending = False
        if pending and stripped in CONTINUE_WORDS.union(CORRECTION_WORDS):
            effective_input = str(pending.get("input") or input_text)
            replay_pending = True

        if not pending and stripped in CONTINUE_WORDS:
            outcome = AgentOutcome(
                text="当前没有待续处理的请求，请直接告诉我你想做什么。",
                status="COMPLETED",
                steps=["整理答复"],
                confidence="MEDIUM",
            )
        else:
            agent = AgentRuntime(settings, state)
            outcome = agent.run_turn(
                user_id=user_id,
                session_id=session_id,
                input_text=effective_input,
                allowed_tools=allowed_tools,
                max_iterations=max_iterations,
                history_pairs=history_pairs,
                slots=session.slots,
                clarification_state=session.clarification,
                trace_id=trace_id,
                on_step=on_step,
            )

        total_usage = UsageInfo(
            prompt_tokens=outcome.usage.prompt_tokens,
            completion_tokens=outcome.usage.completion_tokens,
            latency_ms=outcome.usage.latency_ms,
            model=outcome.usage.model,
        )
        final_text = outcome.text
        steps_list = list(outcome.steps)
        write_attempted = any(name in WRITE_TOOL_NAMES for name in outcome.tool_names)
        if (
            settings.decomposition_enabled
            and outcome.used_query
            and not outcome.degraded
            and outcome.status == "COMPLETED"
            and outcome.query_records
            and outcome.query_total > 0
            and not write_attempted
        ):
            decomp = decompose_query_result(
                settings,
                state,
                records=outcome.query_records,
                query_total=outcome.query_total,
                user_input=effective_input,
                trace_id=trace_id,
                on_step=on_step,
            )
            if decomp.usage and (decomp.usage.prompt_tokens or decomp.usage.completion_tokens):
                total_usage.prompt_tokens += int(decomp.usage.prompt_tokens or 0)
                total_usage.completion_tokens += int(decomp.usage.completion_tokens or 0)
                total_usage.latency_ms += int(decomp.usage.latency_ms or 0)
                if decomp.usage.model:
                    total_usage.model = decomp.usage.model
            if decomp.ok:
                final_text = f"{final_text}\n\n{decomp.markdown}"
                if len(steps_list) < 5:
                    steps_list.append("整理结构化拆解")
            elif decomp.failure_note:
                final_text = f"{final_text}\n{decomp.failure_note}"

        final_text = filter_user_text(final_text)
        emit_answer_chunks(final_text, on_answer)

        data: dict[str, Any] = {
            "sessionId": session_id,
            "taskId": task_id or str(uuid.uuid4()),
            "text": final_text,
            "evidence": outcome.evidence,
            "confidence": outcome.confidence,
            "actions": outcome.actions,
            "usage": total_usage.to_dict(),
            "degraded": outcome.degraded,
            "degradeReason": outcome.degrade_reason,
            "status": outcome.status,
            "steps": steps_list,
            "clarification": outcome.clarification,
        }

        if outcome.blocked_secret:
            logger.warning("chat.turn 命中密钥拦截，不写入会话与历史 session=%s", session_id)
            return data

        now_ms = int(time.time() * 1000)
        snapshot = {
            "text": data["text"],
            "status": data["status"],
            "confidence": data["confidence"],
            "steps": data["steps"],
            "evidence": data["evidence"],
            "actions": data["actions"],
            "clarification": data["clarification"],
            "degraded": data["degraded"],
            "degradeReason": data["degradeReason"],
        }
        session.turns.append(
            {
                "ts": now_ms,
                "user": _cap_history_text(mask_text(input_text)),
                "assistant": mask_obj(snapshot),
            }
        )
        if outcome.degraded:
            previous_input = pending.get("input") if (replay_pending and pending) else None
            previous_written = bool(pending.get("may_have_written")) if (replay_pending and pending) else False
            session.pending_turn = {
                "input": previous_input or input_text,
                "may_have_written": bool(outcome.may_have_written or previous_written),
                "ts": now_ms,
            }
        else:
            session.pending_turn = None
        if outcome.status == "NEEDS_CLARIFICATION" and outcome.clarification_state:
            session.clarification = outcome.clarification_state
        else:
            session.clarification = None
        if outcome.tool_names:
            session.intent = outcome.tool_names[-1]
        # 会话持久化前脱敏：槽位值与待续轮原输入不得以明文 PII/密钥落会话存储
        if session.slots:
            session.slots = mask_obj(session.slots)
        if isinstance(session.pending_turn, dict) and isinstance(session.pending_turn.get("input"), str):
            session.pending_turn["input"] = mask_text(session.pending_turn["input"])
        try:
            state.session_store.save(session)
        except Exception:
            logger.warning("chat.turn 会话保存失败 session=%s", session_id)
        try:
            state.history_store.append_turn(user_id, session_id, input_text, snapshot)
        except Exception:
            logger.warning("chat.turn 历史写入失败 session=%s", session_id)

        return data
