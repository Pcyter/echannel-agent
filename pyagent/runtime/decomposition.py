"""需求查询结果解构（requirement-result-decomposition）：二次模型调用 + 校验 + Markdown 渲染。"""

from __future__ import annotations

import concurrent.futures
import json
import logging
import time
from dataclasses import dataclass, field
from typing import Any, Sequence

from pyagent.config import Settings
from pyagent.runtime.model_gateway import (
    ChatMessage,
    GuardedModelGateway,
    ModelAccessDenied,
    ModelCallError,
    ModelOutputIncomplete,
    UsageInfo,
)

logger = logging.getLogger("pyagent.decomposition")

DECOMPOSITION_SYSTEM_PROMPT = (
    "你是需求分析助手。请仅基于输入中的需求记录做结构化拆解，输出严格 JSON（不要代码块、不要额外文字）：\n"
    '{"summary":"一句话总结",'
    '"items":[{"reqCode":"需求编号","title":"标题","objective":"目标",'
    '"subtasks":["子任务"],"acceptanceCriteria":["验收标准"],"risks":["风险"],"impactScope":"影响范围"}],'
    '"crossCutting":{"themes":["主题"],"dependencies":["依赖"],"suggestedNextSteps":["建议下一步"]}}\n'
    "要求：items 中的 reqCode 与 title 必须与输入记录完全一致，不得编造输入中不存在的记录或标题。"
)


@dataclass
class DecompositionResult:
    ok: bool
    markdown: str = ""
    usage: UsageInfo = field(default_factory=UsageInfo)
    failure_note: str = ""


def _failure_note(trace_id: str | None, reason: str = "") -> str:
    suffix = f"追踪号：{trace_id}" if trace_id else "追踪号：-"
    extra = f"（{reason}）" if reason else ""
    return f"结构化拆解未完成{extra}，已保留以上查询结果；可以稍后重试或缩小查询范围后再查看。{suffix}"


def _sanitize_records(records: Sequence[dict[str, Any]], max_items: int) -> list[dict[str, Any]]:
    sanitized: list[dict[str, Any]] = []
    for record in records[: max(1, max_items)]:
        if not isinstance(record, dict):
            continue
        sanitized.append(
            {
                "reqCode": record.get("reqCode"),
                "title": record.get("title"),
                "status": record.get("status"),
                "priority": record.get("priority"),
                "type": record.get("type"),
                "description": record.get("description"),
            }
        )
    return sanitized


def _parse_json(content: str) -> dict[str, Any] | None:
    text = (content or "").strip()
    if text.startswith("```"):
        lines = text.splitlines()
        if lines and lines[0].startswith("```"):
            lines = lines[1:]
        if lines and lines[-1].strip().startswith("```"):
            lines = lines[:-1]
        text = "\n".join(lines).strip()
    try:
        parsed = json.loads(text)
        if isinstance(parsed, dict):
            return parsed
    except Exception:
        pass
    start = text.find("{")
    end = text.rfind("}")
    if start != -1 and end > start:
        try:
            parsed = json.loads(text[start : end + 1])
            if isinstance(parsed, dict):
                return parsed
        except Exception:
            return None
    return None


def _md_escape(value: Any) -> str:
    return str(value if value is not None else "").replace("|", "\\|").replace("\n", " ").strip()


def _to_list(value: Any) -> list[str]:
    if isinstance(value, list):
        return [str(item).strip() for item in value if str(item).strip()]
    if isinstance(value, str) and value.strip():
        return [value.strip()]
    return []


def _render_markdown(parsed: dict[str, Any], valid_items: list[dict[str, Any]], truncated_note: str) -> str:
    lines: list[str] = ["### 结构化拆解（由大模型生成，仅供参考）"]
    summary = str(parsed.get("summary") or "").strip()
    if summary:
        lines.append("")
        lines.append(f"**解读**：{summary}")
    lines.append("")
    lines.append("| 需求编号 | 标题 | 目标 | 子任务 | 验收标准 | 风险 | 影响范围 |")
    lines.append("| --- | --- | --- | --- | --- | --- | --- |")
    for item in valid_items:
        lines.append(
            "| "
            + " | ".join(
                [
                    _md_escape(item.get("reqCode")),
                    _md_escape(item.get("title")),
                    _md_escape(item.get("objective")),
                    _md_escape("；".join(_to_list(item.get("subtasks"))) or "—"),
                    _md_escape("；".join(_to_list(item.get("acceptanceCriteria"))) or "—"),
                    _md_escape("；".join(_to_list(item.get("risks"))) or "—"),
                    _md_escape(item.get("impactScope") or "—"),
                ]
            )
            + " |"
        )
    cross = parsed.get("crossCutting")
    if isinstance(cross, dict):
        sections = [
            ("共性主题", _to_list(cross.get("themes"))),
            ("依赖关系", _to_list(cross.get("dependencies"))),
            ("建议下一步", _to_list(cross.get("suggestedNextSteps"))),
        ]
        for title, items in sections:
            if not items:
                continue
            lines.append("")
            lines.append(f"**{title}**")
            lines.extend(f"- {entry}" for entry in items)
    if truncated_note:
        lines.append("")
        lines.append(truncated_note)
    return "\n".join(lines)


def decompose_query_result(
    settings: Settings,
    state: Any | None,
    *,
    records: Sequence[dict[str, Any]],
    query_total: int,
    user_input: str,
    trace_id: str | None,
    on_step=None,
) -> DecompositionResult:
    if not settings.decomposition_enabled:
        return DecompositionResult(ok=False)
    if not records or query_total <= 0:
        return DecompositionResult(ok=False)
    max_items = max(1, int(settings.decomposition_max_items or 10))
    to_use = _sanitize_records(records, max_items)
    if not to_use:
        return DecompositionResult(ok=False)
    over_limit = len(records) > max_items
    truncated_note = (
        f"提示：本次仅对前 {max_items} 条需求做结构化拆解，其余需求可缩小查询范围后再查看。" if over_limit else ""
    )
    payload = json.dumps(
        {"question": (user_input or "")[:500], "records": to_use},
        ensure_ascii=False,
        separators=(",", ":"),
    )
    messages = [
        ChatMessage(role="system", content=DECOMPOSITION_SYSTEM_PROMPT),
        ChatMessage(role="user", content=payload),
    ]
    gateway = (
        state.model_gateway
        if state is not None and getattr(state, "model_gateway", None) is not None
        else GuardedModelGateway(settings)
    )
    timeout_seconds = max(1.0, float(settings.decomposition_timeout_ms or 60000) / 1000.0)
    executor = concurrent.futures.ThreadPoolExecutor(max_workers=1)
    future = executor.submit(
        gateway.chat,
        messages,
        tools=None,
        max_tokens=int(settings.decomposition_max_tokens or 4096),
        purpose="decomposition",
    )
    started = time.perf_counter()
    usage = UsageInfo()
    try:
        try:
            response = future.result(timeout=timeout_seconds)
        except concurrent.futures.TimeoutError:
            future.cancel()
            logger.warning("decomposition.timeout elapsedMs=%s", int((time.perf_counter() - started) * 1000))
            return DecompositionResult(ok=False, failure_note=_failure_note(trace_id, "处理超时"))
        except ModelAccessDenied as exc:
            logger.warning("decomposition.blocked category=%s", exc.category)
            reason = "内容被安全策略拦截" if exc.category == "secret" else "内容超过单次上限"
            return DecompositionResult(ok=False, failure_note=_failure_note(trace_id, reason))
        except ModelOutputIncomplete as exc:
            return DecompositionResult(ok=False, usage=exc.usage, failure_note=_failure_note(trace_id))
        except ModelCallError:
            return DecompositionResult(ok=False, failure_note=_failure_note(trace_id))
        except Exception:
            logger.exception("decomposition.call 未预期异常")
            return DecompositionResult(ok=False, failure_note=_failure_note(trace_id))

        usage = response.usage
        parsed = _parse_json(response.content)
        if parsed is None:
            logger.warning("decomposition.parse_failed contentLength=%s", len(response.content or ""))
            return DecompositionResult(ok=False, usage=usage, failure_note=_failure_note(trace_id))

        allowed = {
            str(record.get("reqCode")): record
            for record in to_use
            if record.get("reqCode") is not None
        }
        raw_items = parsed.get("items")
        valid_items: list[dict[str, Any]] = []
        if isinstance(raw_items, list):
            for raw_item in raw_items:
                if not isinstance(raw_item, dict):
                    continue
                code = str(raw_item.get("reqCode") or "").strip()
                title = str(raw_item.get("title") or "").strip()
                matched = allowed.get(code)
                if matched is None:
                    continue  # 丢弃结果集之外的编造条目
                if str(matched.get("title") or "").strip() != title:
                    continue  # 标题不一致丢弃
                valid_items.append(
                    {
                        "reqCode": code,
                        "title": title,
                        "objective": str(raw_item.get("objective") or "").strip(),
                        "subtasks": _to_list(raw_item.get("subtasks")),
                        "acceptanceCriteria": _to_list(raw_item.get("acceptanceCriteria")),
                        "risks": _to_list(raw_item.get("risks")),
                        "impactScope": str(raw_item.get("impactScope") or "").strip(),
                    }
                )
        if not valid_items:
            logger.warning("decomposition.no_valid_items")
            return DecompositionResult(ok=False, usage=usage, failure_note=_failure_note(trace_id))
        markdown = _render_markdown(parsed, valid_items, truncated_note)
        if on_step is not None:
            try:
                on_step("ANSWER", "整理结构化拆解")
            except Exception:
                pass
        return DecompositionResult(ok=True, markdown=markdown, usage=usage)
    finally:
        executor.shutdown(wait=False)
