"""对话工具目录与权限元数据（RDMP 需求工具 + 演示工具）。"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Literal

Permission = Literal["READ_ONLY", "WRITE"]


@dataclass(frozen=True)
class ToolSpec:
    name: str
    permission: Permission
    timeout_seconds: int
    max_result_bytes: int
    description: str


WRITE_TOOL_NAMES: tuple[str, ...] = (
    "rdmp_requirement_create",
    "rdmp_requirement_approve",
    "rdmp_requirement_reject",
)

READ_ONLY_TOOL_NAMES: tuple[str, ...] = (
    "rdmp_requirement_query",
    "rdmp_requirement_query_by_code",
    "read_config_snapshot",
    "summarize_log",
)

TOOL_SPECS: tuple[ToolSpec, ...] = (
    ToolSpec(
        name="rdmp_requirement_create",
        permission="WRITE",
        timeout_seconds=30,
        max_result_bytes=16384,
        description="新建一条需求（需要先授权）",
    ),
    ToolSpec(
        name="rdmp_requirement_query",
        permission="READ_ONLY",
        timeout_seconds=30,
        max_result_bytes=16384,
        description="按条件查询需求列表（只读）",
    ),
    ToolSpec(
        name="rdmp_requirement_query_by_code",
        permission="READ_ONLY",
        timeout_seconds=30,
        max_result_bytes=8192,
        description="按需求编号精确查询需求详情（只读）",
    ),
    ToolSpec(
        name="rdmp_requirement_approve",
        permission="WRITE",
        timeout_seconds=30,
        max_result_bytes=8192,
        description="审批通过处于评审中的需求（需要先授权）",
    ),
    ToolSpec(
        name="rdmp_requirement_reject",
        permission="WRITE",
        timeout_seconds=30,
        max_result_bytes=8192,
        description="驳回处于评审中的需求（必须填写评审意见，需要先授权）",
    ),
    ToolSpec(
        name="read_config_snapshot",
        permission="READ_ONLY",
        timeout_seconds=10,
        max_result_bytes=8192,
        description="读取当前运行配置快照（脱敏，只读演示工具）",
    ),
    ToolSpec(
        name="summarize_log",
        permission="READ_ONLY",
        timeout_seconds=10,
        max_result_bytes=8192,
        description="汇总最近的运行日志摘要（脱敏，只读演示工具）",
    ),
)

_TOOL_BY_NAME: dict[str, ToolSpec] = {spec.name: spec for spec in TOOL_SPECS}


def get_tool_specs() -> tuple[ToolSpec, ...]:
    return TOOL_SPECS


def get_tool_spec(name: str) -> ToolSpec | None:
    return _TOOL_BY_NAME.get(name)


def tool_is_write(name: str) -> bool:
    return name in WRITE_TOOL_NAMES


def tool_catalog() -> list[dict[str, object]]:
    return [
        {
            "name": spec.name,
            "permission": spec.permission,
            "timeoutSeconds": spec.timeout_seconds,
            "maxResultBytes": spec.max_result_bytes,
            "description": spec.description,
        }
        for spec in TOOL_SPECS
    ]
