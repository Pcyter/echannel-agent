"""槽位/意图/字段策略与实体解析辅助（4.4/4.5）。"""

from __future__ import annotations

import re
import time
from typing import Any, Iterable

REQ_CODE_RE = re.compile(r"^REQ-\d{8}-\d+$")
NUMERIC_RE = re.compile(r"^\d+$")

# 槽位来源四种：用户原话 / 上游工具结果 / 解析所得的实体 / 模型推断
SLOT_SOURCE_USER = "user"
SLOT_SOURCE_TOOL = "tool"
SLOT_SOURCE_RESOLVED = "resolved"
SLOT_SOURCE_INFERRED = "inferred"
SLOT_SOURCES = (SLOT_SOURCE_USER, SLOT_SOURCE_TOOL, SLOT_SOURCE_RESOLVED, SLOT_SOURCE_INFERRED)

# REQUIRED_USER / REQUIRED_RESOLVABLE / OPTIONAL
POLICY_REQUIRED_USER = "REQUIRED_USER"
POLICY_REQUIRED_RESOLVABLE = "REQUIRED_RESOLVABLE"
POLICY_OPTIONAL = "OPTIONAL"

TOOL_FIELD_POLICIES: dict[str, dict[str, str]] = {
    "rdmp_requirement_create": {
        "title": POLICY_REQUIRED_USER,
        "description": POLICY_OPTIONAL,
        "type": POLICY_OPTIONAL,
        "priority": POLICY_OPTIONAL,
        "owner": POLICY_OPTIONAL,
        "reviewer": POLICY_OPTIONAL,
    },
    "rdmp_requirement_query": {
        "status": POLICY_OPTIONAL,
        "priority": POLICY_OPTIONAL,
        "type": POLICY_OPTIONAL,
        "keyword": POLICY_OPTIONAL,
        "reqCode": POLICY_OPTIONAL,
    },
    "rdmp_requirement_query_by_code": {"reqCode": POLICY_REQUIRED_USER},
    "rdmp_requirement_approve": {"target": POLICY_REQUIRED_RESOLVABLE, "remark": POLICY_OPTIONAL},
    "rdmp_requirement_reject": {
        "target": POLICY_REQUIRED_RESOLVABLE,
        "opinion": POLICY_REQUIRED_USER,
    },
}

INTERNAL_SLOT_FIELDS = frozenset({"page", "size", "version", "limit", "before", "offset"})
FREE_TEXT_FIELDS = frozenset({"title", "keyword", "description", "opinion"})

FIELD_LABELS: dict[str, str] = {
    "title": "需求标题",
    "description": "需求描述",
    "type": "需求类型",
    "priority": "优先级",
    "owner": "负责人",
    "reviewer": "审批人",
    "target": "目标需求",
    "reqCode": "需求编号",
    "opinion": "评审意见",
    "remark": "备注",
    "status": "需求状态",
    "keyword": "关键词",
}


def field_label(field: str) -> str:
    return FIELD_LABELS.get(field, field)


def is_req_code(value: Any) -> bool:
    return isinstance(value, str) and bool(REQ_CODE_RE.match(value.strip()))


def is_numeric_id(value: Any) -> bool:
    return isinstance(value, str) and bool(NUMERIC_RE.match(value.strip()))


def now_ts() -> float:
    return time.time()


def set_slot(
    slots: dict[str, dict[str, dict[str, Any]]],
    tool: str,
    field: str,
    value: Any,
    source: str,
) -> bool:
    """写入槽位；内部调用参数、无依据的模型推断自由文本、非法来源一律不落槽。"""
    if field in INTERNAL_SLOT_FIELDS or value is None or value == "":
        return False
    if source not in SLOT_SOURCES:
        return False
    if source == SLOT_SOURCE_INFERRED and field in FREE_TEXT_FIELDS:
        return False
    slots.setdefault(tool, {})[field] = {"value": value, "source": source, "ts": now_ts()}
    return True


def set_slots_from_tool_args(
    slots: dict[str, dict[str, dict[str, Any]]],
    tool: str,
    args: dict[str, Any],
    *,
    source: str = SLOT_SOURCE_USER,
) -> None:
    for field, value in (args or {}).items():
        if field not in INTERNAL_SLOT_FIELDS and value is not None and value != "":
            set_slot(slots, tool, field, value, source)


def mark_target_resolved(
    slots: dict[str, dict[str, dict[str, Any]]],
    tool: str,
    *,
    requirement_id: int | None,
    req_code: str | None,
) -> None:
    if requirement_id is not None:
        set_slot(slots, tool, "id", requirement_id, SLOT_SOURCE_RESOLVED)
    if req_code:
        set_slot(slots, tool, "reqCode", req_code, SLOT_SOURCE_RESOLVED)


def tool_slots(slots: dict[str, dict[str, dict[str, Any]]], tool: str) -> dict[str, Any]:
    return {field: item.get("value") for field, item in (slots.get(tool) or {}).items() if isinstance(item, dict)}


def user_fact_slots(slots: dict[str, dict[str, dict[str, Any]]], tool: str) -> list[str]:
    """返回可用于「已记下的信息」的业务字段（仅 user/tool/resolved 来源，排除分页与版本）。"""
    lines: list[str] = []
    for field, item in (slots.get(tool) or {}).items():
        if field in INTERNAL_SLOT_FIELDS or not isinstance(item, dict):
            continue
        source = item.get("source")
        if source == SLOT_SOURCE_INFERRED:
            lines.append(f"{field_label(field)}（理解为 {item.get('value')}）")
        elif source in (SLOT_SOURCE_USER, SLOT_SOURCE_TOOL, SLOT_SOURCE_RESOLVED):
            lines.append(f"{field_label(field)}：{item.get('value')}")
    return lines


def missing_required_fields(tool: str, slots: dict[str, dict[str, dict[str, Any]]], provided: Iterable[str]) -> list[str]:
    policy = TOOL_FIELD_POLICIES.get(tool) or {}
    provided_set = set(provided)
    missing: list[str] = []
    for field, kind in policy.items():
        if kind == POLICY_OPTIONAL:
            continue
        if kind == POLICY_REQUIRED_RESOLVABLE and field == "target":
            has_target = any(
                slots.get(tool, {}).get(key) is not None for key in ("id", "reqCode")
            ) or ("id" in provided_set or "reqCode" in provided_set)
            if not has_target:
                missing.append(field)
            continue
        if field not in provided_set and not (slots.get(tool) or {}).get(field):
            missing.append(field)
    return missing


def format_candidates(candidates: list[dict[str, Any]]) -> str:
    lines: list[str] = []
    for index, candidate in enumerate(candidates[:5], 1):
        code = candidate.get("reqCode") or candidate.get("id")
        title = candidate.get("title") or ""
        lines.append(f"{index}. {code}「{title}」")
    return "候选需求：\n" + "\n".join(lines) + "\n请回复序号或完整编号（形如 REQ-YYYYMMDD-NNNN）。"
