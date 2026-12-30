"""审批工作流测试：双链、interrupt_before、身份校验、幂等、重启恢复、查看器、委托失败分类。"""

from __future__ import annotations

from dataclasses import replace
from types import SimpleNamespace

import pytest

from pyagent.config import Settings
from pyagent.graph.delegate import (
    A2aDelegationException,
    A2aTransportError,
    RequirementAnalysisDelegator,
    delegated_task_id,
)
from pyagent.graph.viewer import diagram, trace
from pyagent.graph.workflow import WorkflowService, WorkflowTools


def _settings(tmp_path, **overrides) -> Settings:
    base = Settings.from_env(env_file=None)
    defaults = dict(
        model_provider="mock",
        session_store="memory",
        conversation_store="memory",
        rdmp_base_url="http://127.0.0.1:9",
        delegate_enabled=False,
        graph_checkpoint_type="sqlite",
        graph_checkpoint_dir=str(tmp_path / "checkpoints"),
    )
    defaults.update(overrides)
    return replace(base, **{k: v for k, v in defaults.items() if k in base.__dataclass_fields__})


@pytest.fixture()
def workflow(tmp_path, monkeypatch):
    settings = _settings(tmp_path)
    calls = {"persist": [], "transition": [], "precheck": []}

    def fake_find_similar(self, title):
        return []

    def fake_persist(self, **kwargs):
        calls["persist"].append(kwargs)
        return {"requirementId": "101", "reqCode": "REQ-20261230-0101"}

    def fake_precheck(self, requirement_id, req_code):
        calls["precheck"].append((requirement_id, req_code))
        return {
            "requirementId": "55",
            "reqCode": "REQ-20261230-0055",
            "status": "REVIEWING",
            "version": 3,
        }

    def fake_transition(self, **kwargs):
        calls["transition"].append(kwargs)
        status = "REJECTED" if kwargs["action"] == "reject" else "SCHEDULED"
        return {"requirementId": kwargs.get("requirement_id") or "55", "status": status, "version": 4}

    monkeypatch.setattr(WorkflowTools, "find_similar", fake_find_similar)
    monkeypatch.setattr(WorkflowTools, "persist_requirement", fake_persist)
    monkeypatch.setattr(WorkflowTools, "precheck_existing", fake_precheck)
    monkeypatch.setattr(WorkflowTools, "transition_existing", fake_transition)
    service = WorkflowService(settings)
    return SimpleNamespace(service=service, settings=settings, calls=calls, tmp_path=tmp_path)


def _submit_new(service: WorkflowService, workflow_id: str, reviewer: str = "alice") -> dict:
    return service.submit(
        workflow_id=workflow_id,
        title="登录失败重试",
        description="登录失败后重试优化",
        priority="P1",
        trace_id="trace-wf",
        user_id="reporter",
        reviewer=reviewer,
        target=None,
    )


def test_submit_without_reviewer_creates_no_checkpoint(workflow) -> None:
    view = workflow.service.submit(
        workflow_id="wf-no-reviewer",
        title="标题",
        description="描述",
        priority="P1",
        trace_id="tr",
        user_id="reporter",
        reviewer="",
        target=None,
    )
    assert view["status"] == "NEEDS_INPUT"
    assert view["missingFields"] == ["需求审批人"]
    assert "审批人" in view["failure"]
    state = SimpleNamespace(graph_runtime=workflow.service)
    assert trace(state, "wf-no-reviewer") == []
    assert workflow.service.view("wf-no-reviewer")["status"] == ""


def test_new_chain_interrupt_and_decision_flow(workflow) -> None:
    service = workflow.service
    view = _submit_new(service, "wf-new-1", reviewer="alice")
    assert view["status"] == "AWAITING_APPROVAL"
    assert view["reviewMode"] == "NEW"
    assert view["traceId"] == "trace-wf"
    assert "同意立项。" in view["approvalOpinion"]
    assert view["analysis"]
    assert workflow.calls["persist"] == []

    # 驳回意见为空：保持中断
    rejected = service.decide("wf-new-1", "REJECT", "   ", "tr-2", "alice")
    assert rejected["status"] == "AWAITING_APPROVAL"
    assert "驳回" in rejected["failure"]
    assert workflow.calls["persist"] == []

    # 身份不匹配：零写入保持中断
    mismatch = service.decide("wf-new-1", "APPROVE", "同意", "tr-3", "bob")
    assert mismatch["status"] == "AWAITING_APPROVAL"
    assert "alice" in mismatch["failure"] and "审批人" in mismatch["failure"]
    assert workflow.calls["persist"] == []

    # 审批人批准 → 落库
    approved = service.decide("wf-new-1", "APPROVE", "同意", "tr-4", "alice")
    assert approved["status"] == "PERSISTED"
    assert approved["requirementId"] == "101"
    assert len(workflow.calls["persist"]) == 1
    kwargs = workflow.calls["persist"][0]
    assert kwargs["title"] == "登录失败重试"
    assert kwargs["reviewer"] == "alice"
    assert kwargs["opinion"]

    # 重复决策幂等：不产生第二次落库
    again = service.decide("wf-new-1", "APPROVE", "同意", "tr-5", "alice")
    assert again["status"] == "PERSISTED"
    assert len(workflow.calls["persist"]) == 1


def test_existing_review_chain_modify(workflow) -> None:
    service = workflow.service
    view = service.submit(
        workflow_id="wf-ex-1",
        title="",
        description="",
        priority="",
        trace_id="tr-ex",
        user_id="approver",
        reviewer="",
        target={"requirementId": "55", "reqCode": "", "version": 3},
    )
    assert view["status"] == "AWAITING_APPROVAL"
    assert view["reviewMode"] == "EXISTING"
    assert view["targetRequirementId"] == "55"
    assert "既有需求评审" in view["analysis"]
    assert "REQ-20261230-0055" in view["analysis"]

    # 既有需求评审只需要身份存在，不需要与 reviewer 比对
    decided = service.decide("wf-ex-1", "MODIFY", "修改后的评审意见", "tr-ex-2", "any-user")
    assert decided["status"] == "PERSISTED"
    assert len(workflow.calls["transition"]) == 1
    kwargs = workflow.calls["transition"][0]
    assert kwargs["action"] == "approve"
    assert kwargs["remark"] == "修改后的评审意见"
    assert kwargs["version"] == 3


def test_existing_version_conflict_fails(workflow, monkeypatch) -> None:
    def stale_precheck(self, requirement_id, req_code):
        return {"requirementId": "55", "reqCode": "REQ-20261230-0055", "status": "REVIEWING", "version": 5}

    monkeypatch.setattr(WorkflowTools, "precheck_existing", stale_precheck)
    view = workflow.service.submit(
        workflow_id="wf-ex-conflict",
        title="",
        description="",
        priority="",
        trace_id="tr",
        user_id="approver",
        reviewer="",
        target={"requirementId": "55", "reqCode": "", "version": 3},
    )
    assert view["status"] == "FAILED"
    assert "已被他人修改" in view["failure"] and "5" in view["failure"]


def test_checkpoint_restart_recovery(workflow) -> None:
    service = workflow.service
    view = _submit_new(service, "wf-restart", reviewer="alice")
    assert view["status"] == "AWAITING_APPROVAL"

    restarted = WorkflowService(workflow.settings)
    recovered = restarted.view("wf-restart")
    assert recovered["status"] == "AWAITING_APPROVAL"
    assert recovered["approvalOpinion"]
    decided = restarted.decide("wf-restart", "APPROVE", "同意", "tr-r", "alice")
    assert decided["status"] == "PERSISTED"
    assert decided["requirementId"] == "101"
    assert len(workflow.calls["persist"]) == 1


def test_viewer_diagram_and_trace_readonly(workflow) -> None:
    mermaid = diagram("mermaid")
    assert mermaid["type"] == "mermaid"
    for label in ("需求提交", "需求分析", "审批意见生成", "落库", "待补充", "失败"):
        assert label in mermaid["content"]
    plantuml = diagram("plantuml")
    assert plantuml["type"] == "plantuml"
    assert plantuml["content"].strip().startswith("@startuml")
    assert "需求提交" in plantuml["content"] and "persist" in plantuml["content"]

    state = SimpleNamespace(graph_runtime=workflow.service)
    assert trace(state, "wf-not-exists") == []
    _submit_new(workflow.service, "wf-trace", reviewer="alice")
    before = workflow.service.view("wf-trace")
    steps = trace(state, "wf-trace")
    assert steps, "应有 checkpoint 轨迹"
    for step in steps:
        assert {"node", "next", "state"} <= set(step)
    assert any(step["next"] == "persist" for step in steps)
    after = workflow.service.view("wf-trace")
    assert after["status"] == before["status"] == "AWAITING_APPROVAL"


def test_delegator_client_reuse_and_polling(tmp_path) -> None:
    settings = replace(_settings(tmp_path), delegate_enabled=True)

    class FakeClient:
        def __init__(self) -> None:
            self.task_checks = 0
            self.sends = 0
            self.polls = 0
            self.captured: dict | None = None

        def discover(self):
            return {
                "skills": [{"id": "requirement_analysis"}],
                "supportedInterfaces": [{"protocolBinding": "JSONRPC", "protocolVersion": "1.0"}],
            }

        def get_task(self, task_id, **kwargs):
            self.task_checks += 1
            if self.task_checks == 1:
                return {"error": {"code": -32602}}
            self.polls += 1
            if self.polls == 1:
                return {"result": {"status": {"state": "working"}}}
            return {
                "result": {
                    "status": {"state": "completed"},
                    "metadata": {
                        "analysis": {
                            "status": "COMPLETED",
                            "summary": "登录流程存在风险",
                            "risks": ["超时处理"],
                            "suggestions": ["补充重试"],
                            "taskId": task_id,
                        }
                    },
                }
            }

        def send_message(self, text, extra_params, **kwargs):
            self.sends += 1
            self.captured = extra_params
            return {"result": {"status": {"state": "working"}}}

    from pyagent.graph.delegate import AnalysisCommand, RequirementAnalysisDelegator

    fake = FakeClient()
    delegator = RequirementAnalysisDelegator(settings, client=fake)
    result = delegator.analyze(
        AnalysisCommand(
            workflow_id="wf-d",
            title="登录",
            description="登录失败后重试优化",
            priority="P1",
            trace_id="tr",
            user_id="u",
            req_code="REQ-20261230-0001",
        )
    )
    assert result is not None
    assert result.summary == "登录流程存在风险"
    assert result.risks == ["超时处理"] and result.suggestions == ["补充重试"]
    assert fake.sends == 1 and fake.polls == 2
    assert fake.captured is not None
    assert fake.captured["analysisMode"] == "requirement_analysis"
    assert fake.captured["taskId"] == "a2a-analyze-wf-d"
    assert fake.captured["requirementCode"] == "REQ-20261230-0001"


def test_delegation_task_id_and_failure_messages() -> None:
    assert delegated_task_id("wf-1") == "a2a-analyze-wf-1"
    long_id = "wf-" + "x" * 200
    derived = delegated_task_id(long_id)
    assert derived.startswith("a2a-analyze-") and len(derived) == len("a2a-analyze-") + 32
    timeout = RequirementAnalysisDelegator._failure(A2aTransportError("TIMEOUT"), "t1")
    assert "超时" in timeout.message and "任务已保留" in timeout.message
    unreachable = RequirementAnalysisDelegator._failure(A2aTransportError("UNREACHABLE", 503), "t2")
    assert "状态码 503" in unreachable.message and "不可达" in unreachable.message
    unavailable = RequirementAnalysisDelegator._failure(A2aTransportError("UNAVAILABLE"), "t3")
    assert "不可用" in unavailable.message
    assert isinstance(timeout, A2aDelegationException)
