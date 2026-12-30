"""ReAct/Agent 对话编排（阶段事件、有界循环、工具执行、澄清与降级）。"""

from __future__ import annotations

import logging
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Any, Callable, Sequence

from pyagent.config import Settings, MAX_ITERATIONS_DEFAULT, MAX_ITERATIONS_MAX, MAX_ITERATIONS_MIN
from pyagent.runtime.guard import mask_obj
from pyagent.runtime.model_gateway import (
    ChatMessage,
    GuardedModelGateway,
    ModelAccessDenied,
    ModelCallError,
    ModelOutputIncomplete,
    UsageInfo,
)
from pyagent.runtime.persona import (
    build_system_prompt,
    clarification_prompt,
    filter_user_text,
    tool_name_label,
)
from pyagent.runtime.slots import (
    SLOT_SOURCE_RESOLVED,
    SLOT_SOURCE_TOOL,
    SLOT_SOURCE_USER,
    field_label,
    missing_required_fields,
    set_slot,
    set_slots_from_tool_args,
)
from pyagent.runtime.tools import ToolResult, ToolRunner, langchain_tool_schemas
from pyagent.tool_registry import get_tool_spec

logger = logging.getLogger("pyagent.agent")

MAX_STEPS = 5
MAX_STEP_CHARS = 20


def clamp_iterations(value: int | None) -> int:
    if value is None:
        return MAX_ITERATIONS_DEFAULT
    try:
        number = int(value)
    except (TypeError, ValueError):
        return MAX_ITERATIONS_DEFAULT
    return max(MAX_ITERATIONS_MIN, min(MAX_ITERATIONS_MAX, number))


@dataclass
class AgentOutcome:
    text: str
    status: str = "COMPLETED"
    steps: list[str] = field(default_factory=list)
    clarification: dict[str, Any] | None = None
    evidence: list[dict[str, Any]] = field(default_factory=list)
    confidence: str = "HIGH"
    actions: list[dict[str, Any]] = field(default_factory=list)
    usage: UsageInfo = field(default_factory=UsageInfo)
    degraded: bool = False
    degrade_reason: str | None = None
    may_have_written: bool = False
    blocked_secret: bool = False
    clarification_state: dict[str, Any] | None = None
    used_query: bool = False
    query_records: list[dict[str, Any]] = field(default_factory=list)
    query_total: int = 0
    tool_names: list[str] = field(default_factory=list)


class _StepCollector:
    def __init__(self, on_step: Callable[[str, str], None] | None) -> None:
        self.items: list[str] = []
        self.phases: list[str] = []
        self.on_step = on_step

    def add(self, phase: str, summary: str) -> None:
        if len(self.items) >= MAX_STEPS:
            return
        text = (summary or "").strip()
        if not text:
            return
        text = text[:MAX_STEP_CHARS]
        if self.items and self.items[-1] == text:
            return
        self.items.append(text)
        self.phases.append(phase)
        if self.on_step is not None:
            try:
                self.on_step(phase, text)
            except Exception:  # pragma: no cover - 进度回调为旁路
                pass


def _accumulate(total: UsageInfo, part: UsageInfo) -> None:
    total.prompt_tokens += int(part.prompt_tokens or 0)
    total.completion_tokens += int(part.completion_tokens or 0)
    total.latency_ms += int(part.latency_ms or 0)
    if part.model:
        total.model = part.model


def _trace_suffix(trace_id: str | None) -> str:
    return f"（追踪号：{trace_id}）" if trace_id else ""


def _evidence_item(tool_name: str, content: str) -> dict[str, Any]:
    return {
        "source": tool_name,
        "line": 0,
        "ts": datetime.now(timezone.utc).isoformat(),
        "snippet": content[:120],
        "masked": True,
    }


def _action_item(tool_name: str, spec_permission: str, requires_authorization: bool) -> dict[str, Any]:
    return {
        "description": tool_name_label(tool_name),
        "risk": "LOW" if spec_permission == "READ_ONLY" else "HIGH",
        "needsApproval": bool(requires_authorization or spec_permission == "WRITE"),
    }


class AgentRuntime:
    def __init__(self, settings: Settings, state: Any | None = None) -> None:
        self.settings = settings
        self.state = state

    def _gateway(self) -> GuardedModelGateway:
        if self.state is not None and getattr(self.state, "model_gateway", None) is not None:
            return self.state.model_gateway
        return GuardedModelGateway(self.settings)

    def run_turn(
        self,
        *,
        user_id: str,
        session_id: str,
        input_text: str,
        allowed_tools: Sequence[str],
        max_iterations: int | None,
        history_pairs: Sequence[tuple[str, str]] = (),
        slots: dict[str, dict[str, dict[str, Any]]] | None = None,
        clarification_state: dict[str, Any] | None = None,
        trace_id: str | None = None,
        on_step: Callable[[str, str], None] | None = None,
    ) -> AgentOutcome:
        steps = _StepCollector(on_step)
        steps.add("UNDERSTAND", "理解你的需求")
        gateway = self._gateway()
        messages: list[ChatMessage] = [
            ChatMessage(
                role="system",
                content=build_system_prompt(
                    allowed_tools=allowed_tools,
                    history_rounds=self.settings.dialogue_history_rounds,
                ),
            )
        ]
        for role, text in history_pairs:
            if role in ("user", "assistant") and text:
                messages.append(ChatMessage(role=role, content=text))
        messages.append(ChatMessage(role="user", content=input_text))

        iterations_limit = clamp_iterations(max_iterations)
        tool_schemas = langchain_tool_schemas()
        tool_runner = ToolRunner(
            self.settings,
            allowed_tools=allowed_tools,
            user_id=user_id,
            trace_id=trace_id,
        )
        usage_total = UsageInfo()
        evidence: list[dict[str, Any]] = []
        actions: list[dict[str, Any]] = []
        tool_names: list[str] = []
        may_have_written = False
        used_query = False
        query_records: list[dict[str, Any]] = []
        query_total = 0

        final_text: str | None = None
        status = "COMPLETED"
        degraded = False
        degrade_reason: str | None = None
        clarification: dict[str, Any] | None = None
        clarification_new_state: dict[str, Any] | None = None
        confidence = "HIGH"
        blocked_secret = False
        iterations_done = 0
        try:
            while iterations_done < iterations_limit:
                iterations_done += 1
                response = gateway.chat(messages, tools=tool_schemas, purpose="dialogue")
                _accumulate(usage_total, response.usage)
                if response.tool_calls:
                    messages.append(
                        ChatMessage(role="assistant", content=response.content or "", tool_calls=response.tool_calls)
                    )
                    stop_loop = False
                    for call_index, call in enumerate(response.tool_calls):
                        label = tool_name_label(call.name)
                        steps.add("ACT", label)
                        spec = get_tool_spec(call.name)
                        if spec is not None and slots is not None:
                            set_slots_from_tool_args(slots, call.name, call.arguments or {}, source=SLOT_SOURCE_USER)
                        result: ToolResult = tool_runner.execute(call.name, call.arguments)
                        tool_names.append(call.name)
                        evidence.append(_evidence_item(call.name, result.content))
                        actions.append(
                            _action_item(
                                call.name,
                                spec.permission if spec is not None else "READ_ONLY",
                                result.requires_authorization,
                            )
                        )
                        if spec is not None and spec.permission == "WRITE" and result.error_code != "ToolNotAllowed":
                            may_have_written = True

                        if result.error_code == "ToolNotAllowed":
                            degraded = True
                            status = "DEGRADED"
                            degrade_reason = "需要授权"
                            confidence = "LOW"
                            final_text = result.content
                            stop_loop = True
                            break
                        if result.error_code == "ToolCallInvalid":
                            degraded = True
                            status = "DEGRADED"
                            degrade_reason = "参数不合法"
                            confidence = "LOW"
                            final_text = result.content
                            stop_loop = True
                            break
                        if result.error_code == "ToolNotAuthorized":
                            degraded = True
                            status = "DEGRADED"
                            degrade_reason = "未授权"
                            confidence = "LOW"
                            final_text = result.content
                            stop_loop = True
                            break
                        if result.error_code == "NeedClarification":
                            fields = [field_label(f) for f in (result.missing or [])] or ["目标需求"]
                            prompt, new_state = self._clarification_for(
                                fields, clarification_state, iterations_done, result.content
                            )
                            clarification = new_state.get("clarification") if new_state else None
                            clarification_new_state = new_state
                            status = "NEEDS_CLARIFICATION"
                            confidence = "MEDIUM"
                            final_text = prompt
                            stop_loop = True
                            break
                        if result.error_code == "VersionConflict":
                            status = "NEEDS_CLARIFICATION"
                            confidence = "MEDIUM"
                            final_text = result.content
                            clarification = {"fields": ["确认重试"], "prompt": result.content}
                            clarification_new_state = {"fields": ["确认重试"], "count": 1}
                            stop_loop = True
                            break
                        if result.error_code == "PreconditionFailed":
                            status = "COMPLETED"
                            confidence = "MEDIUM"
                            final_text = result.content
                            stop_loop = True
                            break
                        if result.ok:
                            if call.name in ("rdmp_requirement_query", "rdmp_requirement_query_by_code") and isinstance(
                                result.data, dict
                            ):
                                records = result.data.get("records")
                                if isinstance(records, list):
                                    used_query = True
                                    query_records = records
                                    query_total = int(result.data.get("total") or len(records))
                                elif result.data.get("reqCode"):
                                    used_query = True
                                    query_records = [result.data]
                                    query_total = 1
                            messages.append(
                                ChatMessage(
                                    role="tool",
                                    content=result.content,
                                    tool_call_id=call.id or f"call_{call_index + 1}",
                                    tool_name=call.name,
                                )
                            )
                            continue
                        # 其它工具失败（上游错误等）：如实告知，不再调用模型
                        degraded = True
                        status = "DEGRADED"
                        degrade_reason = "操作未成功"
                        confidence = "LOW"
                        final_text = result.content
                        stop_loop = True
                        break
                    if stop_loop:
                        break
                    steps.add("OBSERVE", "查看结果")
                    continue
                text = (response.content or "").strip()
                steps.add("ANSWER", "整理答复")
                final_text = text
                break
            else:
                final_text = f"已处理轮次：{iterations_done}，仍未完成全部操作。请确认已记下的信息后继续。"
                status = "NEEDS_CLARIFICATION"
                confidence = "LOW"
                clarification = {"fields": ["待确认信息"], "prompt": "请补充更具体的信息，我会继续处理。"}
                clarification_new_state = {"fields": ["待确认信息"], "count": 1}
        except ModelAccessDenied as exc:
            degraded = True
            status = "DEGRADED"
            confidence = "LOW"
            blocked_secret = exc.category == "secret"
            degrade_reason = "内容被安全策略拦截" if blocked_secret else "内容超过单次上限"
            final_text = exc.user_message + _trace_suffix(trace_id)
            steps.add("ANSWER", "整理答复")
        except ModelOutputIncomplete as exc:
            usage_total = UsageInfo(
                prompt_tokens=exc.usage.prompt_tokens,
                completion_tokens=exc.usage.completion_tokens,
                latency_ms=exc.usage.latency_ms,
                model=exc.usage.model,
            )
            degraded = True
            status = "DEGRADED"
            confidence = "LOW"
            degrade_reason = "回答被截断" if exc.reason == "TRUNCATED" else "回答未能完整生成"
            final_text = exc.user_message + _trace_suffix(trace_id)
            steps.add("ANSWER", "整理答复")
        except ModelCallError as exc:
            degraded = True
            status = "DEGRADED"
            confidence = "LOW"
            degrade_reason = "平台暂时不可用"
            final_text = exc.user_message + _trace_suffix(trace_id)
            steps.add("ANSWER", "整理答复")
        except Exception:
            logger.exception("agent.turn 未预期异常 session=%s", session_id)
            degraded = True
            status = "DEGRADED"
            confidence = "LOW"
            degrade_reason = "平台暂时不可用"
            final_text = f"服务暂时不可用，请稍后重试。{_trace_suffix(trace_id)}"
            steps.add("ANSWER", "整理答复")
        finally:
            tool_runner.close()

        text = filter_user_text((final_text or "").strip()) or "（本轮没有生成可展示的内容）"
        if degraded:
            if trace_id and "追踪号" not in text:
                text = f"{text}{_trace_suffix(trace_id)}"
            status = "DEGRADED"
        if status == "DEGRADED" and not clarification:
            clarification = None
        if status == "NEEDS_CLARIFICATION" and clarification:
            clarification = mask_obj(clarification)
        evidence = mask_obj(evidence)
        actions = mask_obj(actions)
        steps_items = steps.items[:MAX_STEPS]
        return AgentOutcome(
            text=text,
            status=status,
            steps=steps_items,
            clarification=clarification,
            evidence=evidence,
            confidence=confidence,
            actions=actions,
            usage=usage_total,
            degraded=degraded,
            degrade_reason=degrade_reason,
            may_have_written=may_have_written,
            blocked_secret=blocked_secret,
            clarification_state=clarification_new_state,
            used_query=used_query,
            query_records=query_records,
            query_total=query_total,
            tool_names=tool_names,
        )

    def _clarification_for(
        self,
        fields: list[str],
        clarification_state: dict[str, Any] | None,
        iterations_done: int,
        fallback_content: str,
    ) -> tuple[str, dict[str, Any] | None]:
        previous = clarification_state or {}
        previous_fields = previous.get("fields") if isinstance(previous, dict) else None
        previous_count = int(previous.get("count") or 0) if isinstance(previous, dict) else 0
        count = previous_count + 1 if previous_fields == fields else 1
        if count >= 4:
            prompt = (
                f"已处理轮次：{iterations_done}。待确认：{'、'.join(fields)} 尚未确认，"
                "你可以补充信息后继续，我会据此处理。"
            )
            return prompt, None
        if count == 1:
            prompt = clarification_prompt(fields) if not fallback_content else (
                fallback_content if fallback_content.strip().endswith(("。", "！", "？")) and "？" in fallback_content
                else clarification_prompt(fields)
            )
        else:
            prompt = (
                f"仍需要你确认{fields[0]}：可以给出具体名称，或提供形如 REQ-YYYYMMDD-NNNN 的编号，"
                "也可以先告诉我要查询的关键词，我先帮你定位候选。"
            )
        state = {"fields": fields, "count": count, "clarification": {"fields": fields, "prompt": prompt}}
        return prompt, state
