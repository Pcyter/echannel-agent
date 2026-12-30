"""工作流查看器：只读结构图（Mermaid/PlantUML）与 checkpoint 轨迹。永不推进流程。"""

from __future__ import annotations

import logging
from typing import Any

from pyagent.graph.workflow import get_workflow_service

logger = logging.getLogger("pyagent.graph.viewer")

DIAGRAM_TITLE = "需求审批工作流"

MERMAID_DIAGRAM = """graph TD
    __start__([开始]) --> submit[需求提交]
    submit -->|new| analyze[需求分析]
    submit -->|existing| review_precheck[既有需求预检]
    submit -->|needs_input 待补充| __end__([结束])
    submit -->|failed 失败| __end__
    analyze -->|continue| approval_opinion[审批意见生成]
    analyze -->|failed 失败| __end__
    review_precheck -->|continue| approval_opinion
    review_precheck -->|failed 失败| __end__
    approval_opinion -->|new| persist[落库（人工中断 persist）]
    approval_opinion -->|existing| review_persist[既有评审流转（人工中断 review_persist）]
    approval_opinion -->|failed 失败| __end__
    persist --> __end__
    review_persist --> __end__
    classDef interrupt fill:#fff3cd,stroke:#d39e00,stroke-dasharray: 4 3;
    class persist,review_persist interrupt;
"""

PLANTUML_DIAGRAM = """@startuml
title 需求审批工作流
start
:需求提交;
switch (提交校验)
case (new)
  :需求分析;
case (existing)
  :既有需求预检;
case (待补充 / 失败)
  stop
endswitch
switch (分析/预检结果)
case (continue)
  :审批意见生成;
case (失败)
  stop
endswitch
note right: 人工中断点：persist / review_persist 执行前等待审批
switch (入口模式)
case (new)
  :落库（人工中断 persist）;
case (existing)
  :既有评审流转（人工中断 review_persist）;
case (失败)
  stop
endswitch
stop
@enduml
"""


def diagram(type_value: str | None) -> dict[str, str]:
    is_plantuml = (type_value or "").strip().lower() == "plantuml"
    if is_plantuml:
        return {"type": "plantuml", "content": PLANTUML_DIAGRAM}
    return {"type": "mermaid", "content": MERMAID_DIAGRAM}


def _snapshot_node(snapshot: Any, next_nodes: tuple[str, ...]) -> str:
    metadata = getattr(snapshot, "metadata", None) or {}
    if isinstance(metadata, dict):
        writes = metadata.get("writes")
        if isinstance(writes, dict) and writes:
            return str(list(writes.keys())[-1])
        if metadata.get("source") == "input":
            return "__start__"
    return next_nodes[0] if next_nodes else "END"


def trace(state: Any, workflow_id: str) -> list[dict[str, Any]]:
    """按时间正序返回轨迹步骤（node / next / state 快照）；不存在时返回空列表。只读。"""
    service = get_workflow_service(state)
    config = {"configurable": {"thread_id": workflow_id}}
    with service._lock:  # noqa: SLF001 - 共享锁保证读取一致性，不调用任何推进方法
        history = list(service.graph.get_state_history(config))
    if not history:
        return []
    steps: list[dict[str, Any]] = []
    for snapshot in reversed(history):
        values = getattr(snapshot, "values", None)
        state_dict = dict(values) if isinstance(values, dict) else {}
        raw_next = getattr(snapshot, "next", ()) or ()
        next_nodes = tuple(str(node) for node in raw_next if node not in ("__end__", "__start__"))
        try:
            snapshot_copy = {key: value for key, value in state_dict.items()}
        except Exception:
            snapshot_copy = {}
        steps.append(
            {
                "node": _snapshot_node(snapshot, next_nodes),
                "next": next_nodes[0] if next_nodes else "",
                "state": snapshot_copy,
            }
        )
    return steps
