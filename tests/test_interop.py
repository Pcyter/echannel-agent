"""互联与网关测试：AgentCard、A2A JSON-RPC、AG-UI、网关限流/CORS/trace/日志。"""

from __future__ import annotations

import json
import logging
import time
from dataclasses import replace
from types import SimpleNamespace

import pytest
from fastapi.testclient import TestClient

from pyagent.config import Settings
from pyagent.gateway.rate_limit import RateLimitLogger
from pyagent.graph.workflow import WorkflowTools
from pyagent.main import build_apps, create_internal_app
from pyagent.state import build_state


def _settings(tmp_path, **overrides) -> Settings:
    base = Settings.from_env(env_file=None)
    defaults = dict(
        model_provider="mock",
        session_store="memory",
        conversation_store="memory",
        rdmp_base_url="http://127.0.0.1:9",
        delegate_enabled=False,
        graph_checkpoint_type="memory",
        a2a_task_store_dir=str(tmp_path / "a2a-tasks"),
        rate_limit_capacity=10,
        rate_limit_refill_per_second=5.0,
        rate_limit_log_max_per_second=20,
    )
    defaults.update(overrides)
    return replace(base, **{k: v for k, v in defaults.items() if k in base.__dataclass_fields__})


@pytest.fixture()
def ctx(tmp_path, monkeypatch):
    settings = _settings(tmp_path)
    monkeypatch.setattr(WorkflowTools, "find_similar", lambda self, title: [])
    monkeypatch.setattr(
        WorkflowTools,
        "persist_requirement",
        lambda self, **kwargs: {"requirementId": "77", "reqCode": "REQ-20261230-0077"},
    )
    monkeypatch.setattr(
        WorkflowTools,
        "precheck_existing",
        lambda self, requirement_id, req_code: {
            "requirementId": "55",
            "reqCode": "REQ-20261230-0055",
            "status": "REVIEWING",
            "version": 3,
        },
    )
    monkeypatch.setattr(
        WorkflowTools,
        "transition_existing",
        lambda self, **kwargs: {
            "requirementId": kwargs.get("requirement_id") or "55",
            "status": "SCHEDULED",
            "version": 4,
        },
    )
    state = build_state(settings)
    app = create_internal_app(settings, state)
    with TestClient(app) as client:
        yield SimpleNamespace(client=client, settings=settings, state=state, tmp_path=tmp_path)


def test_agent_cards_by_prefix_and_bare(ctx) -> None:
    runtime = ctx.client.get("/api/runtime/.well-known/agent-card.json")
    assert runtime.status_code == 200
    runtime_card = runtime.json()
    assert runtime_card["name"] == "echannel-agent-runtime"
    assert runtime_card["protocolVersion"] == "1.0"
    assert {s["id"] for s in runtime_card["skills"]} >= {"dialogue_qa", "requirement_analysis"}

    graph = ctx.client.get("/api/graph/.well-known/agent-card.json")
    assert graph.status_code == 200
    graph_card = graph.json()
    assert graph_card["name"] == "echannel-agent-graph"
    assert graph_card["capabilities"]["streaming"] is False
    assert any(s["id"] == "requirement_approval_workflow" for s in graph_card["skills"])

    bare = ctx.client.get("/.well-known/agent-card.json").json()
    assert bare["name"] == "echannel-agent"
    skill_ids = {s["id"] for s in bare["skills"]}
    assert {"dialogue_qa", "requirement_analysis", "requirement_approval_workflow"} <= skill_ids


def test_a2a_jsonrpc_errors(ctx) -> None:
    headers = {"X-User-Id": "u-a2a"}

    invalid = ctx.client.post("/a2a", json={"jsonrpc": "1.0", "id": "1", "method": "GetTask"})
    assert invalid.status_code == 200 and invalid.json()["error"]["code"] == -32600

    bad_version = ctx.client.post(
        "/a2a",
        headers=headers,
        json={
            "jsonrpc": "2.0",
            "id": "2",
            "method": "GetTask",
            "params": {"protocolVersion": "0.9", "id": "t"},
        },
    )
    assert bad_version.status_code == 200 and bad_version.json()["error"]["code"] == -32001

    no_identity = ctx.client.post(
        "/a2a", json={"jsonrpc": "2.0", "id": "3", "method": "GetTask", "params": {"id": "t"}}
    )
    assert no_identity.status_code == 200 and no_identity.json()["error"]["code"] == -32002

    unknown_method = ctx.client.post(
        "/a2a",
        headers=headers,
        json={"jsonrpc": "2.0", "id": "4", "method": "UnknownMethod", "params": {}},
    )
    assert unknown_method.status_code == 200 and unknown_method.json()["error"]["code"] == -32601

    missing_id = ctx.client.post(
        "/a2a", headers=headers, json={"jsonrpc": "2.0", "id": "5", "method": "GetTask", "params": {}}
    )
    assert missing_id.json()["error"]["code"] == -32602

    unknown_task = ctx.client.post(
        "/a2a",
        headers=headers,
        json={"jsonrpc": "2.0", "id": "6", "method": "GetTask", "params": {"id": "no-such-task"}},
    )
    assert unknown_task.status_code == 200 and unknown_task.json()["error"]["code"] == -32602
    assert "任务不存在" in unknown_task.json()["error"]["message"]

    bad_json = ctx.client.post("/a2a", content="not-json", headers={"Content-Type": "application/json"})
    assert bad_json.status_code == 200 and bad_json.json()["error"]["code"] == -32700


def test_runtime_a2a_dialogue_and_get_task(ctx) -> None:
    headers = {"X-User-Id": "u-dialogue"}
    send = ctx.client.post(
        "/a2a",
        headers=headers,
        json={
            "jsonrpc": "2.0",
            "id": "r1",
            "method": "SendMessage",
            "params": {
                "protocolVersion": "1.0",
                "taskId": "a2a-dialogue-1",
                "sessionId": "sess-a2a",
                "message": {"role": "user", "messageId": "m1", "parts": [{"kind": "text", "text": "你好"}]},
            },
        },
    )
    assert send.status_code == 200
    body = send.json()
    assert body["jsonrpc"] == "2.0" and body["error"] is None
    result = body["result"]
    assert result["id"] == "a2a-dialogue-1"
    assert result["status"]["state"] == "completed"

    fetched = ctx.client.post(
        "/a2a",
        headers=headers,
        json={"jsonrpc": "2.0", "id": "r2", "method": "GetTask", "params": {"id": "a2a-dialogue-1"}},
    ).json()["result"]
    assert fetched["status"]["state"] == "completed"


def test_runtime_a2a_async_delegation_working_to_terminal(ctx) -> None:
    headers = {"X-User-Id": "u-delegate"}
    send = ctx.client.post(
        "/a2a",
        headers=headers,
        json={
            "jsonrpc": "2.0",
            "id": "d1",
            "method": "SendMessage",
            "params": {
                "protocolVersion": "1.0",
                "taskId": "a2a-analyze-wf-1",
                "sessionId": "wf-wf-1",
                "analysisMode": "requirement_analysis",
                "requirementTitle": "登录失败重试",
                "requirementDescription": "登录失败后重试优化",
                "requirementPriority": "P1",
                "message": {"role": "user", "messageId": "m1", "parts": [{"kind": "text", "text": "请分析"}]},
            },
        },
    ).json()["result"]
    assert send["id"] == "a2a-analyze-wf-1"
    assert send["status"]["state"] in ("working", "completed", "failed", "input-required", "auth-required")

    state_value = send["status"]["state"]
    result = send
    for _ in range(100):
        if state_value not in ("working",):
            break
        time.sleep(0.05)
        result = ctx.client.post(
            "/a2a",
            headers=headers,
            json={"jsonrpc": "2.0", "id": "d2", "method": "GetTask", "params": {"id": "a2a-analyze-wf-1"}},
        ).json()["result"]
        state_value = result["status"]["state"]
    assert state_value in ("completed", "failed", "input-required", "auth-required")
    metadata = result.get("metadata") or {}
    analysis = metadata.get("analysis")
    assert isinstance(analysis, dict)
    assert analysis.get("status") in (
        "COMPLETED",
        "NEEDS_CLARIFICATION",
        "DEGRADATION",
        "DEGRADED",
        "AUTHORIZATION_REQUIRED",
    )
    assert analysis.get("summary")
    files = list((ctx.tmp_path / "a2a-tasks").glob("*.json"))
    assert files, "终态任务应落盘 ./data/a2a-tasks/<taskId>.json"


def test_graph_a2a_submit_decide_and_get_task(ctx) -> None:
    headers = {"X-User-Id": "alice"}
    send = ctx.client.post(
        "/a2a",
        headers=headers,
        json={
            "jsonrpc": "2.0",
            "id": "g1",
            "method": "SendMessage",
            "params": {
                "protocolVersion": "1.0",
                "workflowId": "wf-a2a-1",
                "title": "登录失败重试",
                "description": "登录失败后重试优化",
                "reviewer": "alice",
            },
        },
    ).json()
    assert send["error"] is None
    task = send["result"]
    assert task["id"] == "wf-a2a-1"
    assert task["status"]["state"] == "input-required"
    assert task["metadata"]["status"] == "AWAITING_APPROVAL"
    assert task["metadata"]["workflowId"] == "wf-a2a-1"

    got = ctx.client.post(
        "/a2a",
        headers=headers,
        json={"jsonrpc": "2.0", "id": "g2", "method": "GetTask", "params": {"id": "wf-a2a-1"}},
    ).json()
    assert got["error"] is None and got["result"]["metadata"]["status"] == "AWAITING_APPROVAL"

    # 批准需要显式授权 rdmp_requirement_persist
    unauthorized = ctx.client.post(
        "/a2a",
        headers=headers,
        json={
            "jsonrpc": "2.0",
            "id": "g3",
            "method": "SendMessage",
            "params": {"protocolVersion": "1.0", "workflowId": "wf-a2a-1", "action": "decide", "decision": "APPROVE", "opinion": "同意"},
        },
    ).json()
    assert unauthorized["error"]["code"] == -32002

    approved = ctx.client.post(
        "/a2a",
        headers={"X-User-Id": "alice", "X-Allowed-Tools": "rdmp_requirement_persist"},
        json={
            "jsonrpc": "2.0",
            "id": "g4",
            "method": "SendMessage",
            "params": {"protocolVersion": "1.0", "workflowId": "wf-a2a-1", "action": "decide", "decision": "APPROVE", "opinion": "同意"},
        },
    ).json()
    assert approved["error"] is None
    assert approved["result"]["status"]["state"] == "completed"
    assert approved["result"]["metadata"]["status"] == "PERSISTED"
    assert approved["result"]["metadata"]["requirementId"] == "77"

    fetched = ctx.client.post(
        "/a2a",
        headers=headers,
        json={"jsonrpc": "2.0", "id": "g5", "method": "GetTask", "params": {"id": "wf-a2a-1"}},
    ).json()["result"]
    assert fetched["status"]["state"] == "completed"


def test_agui_stream_and_reject_resume(ctx) -> None:
    headers = {"X-User-Id": "u-agui", "Accept": "text/event-stream", "X-Trace-Id": "trace-agui"}
    resp = ctx.client.post(
        "/agui",
        headers=headers,
        json={"threadId": "thread-1", "runId": "run-1", "message": "你好"},
    )
    assert resp.status_code == 200
    assert "text/event-stream" in (resp.headers.get("content-type") or "")
    raw = resp.text
    assert "event: RUN_STARTED" in raw
    assert "event: RUN_FINISHED" in raw
    assert '"status":"completed"' in raw
    assert '"traceId":"trace-agui"' in raw
    assert "REASONING_MESSAGE_CONTENT" in raw
    frames = _agui_frames(raw)
    types = [frame["type"] for frame in frames]
    assert types.count("TEXT_MESSAGE_CONTENT") > 1
    content_frames = [frame for frame in frames if frame["type"] == "TEXT_MESSAGE_CONTENT"]
    assert len({frame["messageId"] for frame in content_frames}) == 1
    assert types.index("TEXT_MESSAGE_CONTENT") < types.index("TEXT_MESSAGE_END") < types.index("RUN_FINISHED")
    assert "rdmp_" not in "".join(frame["delta"] for frame in content_frames)
    assert "ToolNotAllowed" not in "".join(frame["delta"] for frame in content_frames)

    reject = ctx.client.post(
        "/agui",
        headers={"X-User-Id": "u-agui", "Accept": "text/event-stream"},
        json={
            "threadId": "thread-2",
            "runId": "run-2",
            "message": "帮我新建需求",
            "resume": [{"interruptId": "thread-2-write-confirm", "decision": "REJECT", "opinion": ""}],
        },
    )
    assert reject.status_code == 200
    assert "event: RUN_FINISHED" in reject.text
    reject_frames = _agui_frames(reject.text)
    reject_deltas = [frame["delta"] for frame in reject_frames if frame["type"] == "TEXT_MESSAGE_CONTENT"]
    assert len(reject_deltas) > 1
    assert "".join(reject_deltas) == "已取消本次操作，未写入任何数据"


def _agui_frames(raw: str) -> list[dict]:
    frames: list[dict] = []
    for block in raw.split("\n\n"):
        data_lines = [line[len("data:"):].strip() for line in block.split("\n") if line.startswith("data:")]
        if data_lines:
            frames.append(json.loads("\n".join(data_lines)))
    return frames


def test_agui_reply_frames_chunked_with_interrupt_contract() -> None:
    from pyagent.interop.agui import _reply_frames

    text = "新建需求需要你授权后才能继续，请确认是否批准。这条说明较长，便于验证多帧增量。"
    reply = {"text": text, "status": "NEEDS_CLARIFICATION", "degraded": True, "degradeReason": "需要授权"}
    frames = _reply_frames("thread-int", "run-int", reply, "trace-int")
    contents = [frame for frame in frames if frame["type"] == "TEXT_MESSAGE_CONTENT"]
    assert len(contents) > 1
    assert len({frame["messageId"] for frame in contents}) == 1
    assert "".join(frame["delta"] for frame in contents) == text
    types = [frame["type"] for frame in frames]
    assert types.index("TEXT_MESSAGE_END") < types.index("RUN_FINISHED")
    finished = frames[-1]
    assert finished["outcome"]["status"] == "interrupted"
    assert finished["outcome"]["interrupts"][0]["prompt"] == text
    assert finished["outcome"]["interrupts"][0]["interruptId"] == "thread-int-write-confirm"
    assert finished["outcome"]["resume"][0]["interruptId"] == "thread-int-write-confirm"


def test_gateway_rate_limit_cors_trace_and_logs(tmp_path, caplog, monkeypatch) -> None:
    monkeypatch.setattr("pyagent.rdmp.db.ping_db", lambda settings: True)
    settings = _settings(
        tmp_path,
        rate_limit_capacity=10,
        rate_limit_refill_per_second=5.0,
        rate_limit_log_max_per_second=20,
    )
    gateway_app, internal_app, state = build_apps(settings)
    caplog.set_level(logging.INFO)
    with TestClient(gateway_app) as gateway:
        statuses = []
        last_body = None
        for index in range(15):
            resp = gateway.get(
                "/api/agent/actuator/health",
                headers={"X-Trace-Id": f"trace-rate-{index}", "X-User-Id": "u-rate"},
            )
            statuses.append(resp.status_code)
            if resp.status_code == 429:
                last_body = resp.json()
                assert resp.json()["traceId"] == f"trace-rate-{index}"
        assert 429 in statuses, f"应出现限流拒绝，实际状态: {statuses}"
        assert last_body is not None
        assert last_body["code"] == 4290
        assert "请求过于频繁" in last_body["message"]
        assert "data" not in last_body

        # rdmp 前缀不受限流影响
        rdmp_resp = gateway.get("/api/rdmp/api/v1/requirements?size=1")
        assert rdmp_resp.status_code != 429

        # CORS 按 Origin 回显，不返回 *
        cors = gateway.get(
            "/api/agent/actuator/health",
            headers={"Origin": "http://evil.example.com"},
        )
        acao = cors.headers.get("access-control-allow-origin")
        assert acao == "http://evil.example.com" and acao != "*"

        # trace 缺失时网关生成 32 位无横线 hex；内部直连生成带横线 UUID
        no_trace = gateway.get("/api/agent/actuator/health")
        generated = no_trace.headers.get("x-trace-id") or ""
        assert len(generated) == 32 and "-" not in generated
        with TestClient(internal_app) as internal:
            internal_resp = internal.get("/actuator/health")
            internal_trace = internal_resp.headers.get("x-trace-id") or ""
            assert "-" in internal_trace

    messages = [record.getMessage() for record in caplog.records]
    assert any("gateway.route" in message and "route=agent" in message for message in messages)
    assert any("gateway.rate-limit.rejected" in message for message in messages)


def test_rate_limit_logger_per_second_gate(caplog) -> None:
    caplog.set_level(logging.WARNING)
    fixed_clock = {"now": 1000.0}
    rate_logger = RateLimitLogger(max_per_second=20, clock=lambda: fixed_clock["now"])
    for _ in range(50):
        rate_logger.record(
            rule="rate-limit",
            key="/api/agent",
            client_ip="127.0.0.1",
            method="GET",
            path="/api/agent/actuator/health",
        )
    messages = [record.getMessage() for record in caplog.records]
    rejected = [m for m in messages if m.startswith("gateway.rate-limit.rejected ")]
    assert len(rejected) == 20
    rate_logger.force_flush()
    summary = [record.getMessage() for record in caplog.records if "gateway.rate-limit.rejected.summary" in record.getMessage()]
    assert len(summary) == 1
    assert "suppressed=30" in summary[0] and "count=50" in summary[0]


def test_admin_endpoints_and_health(ctx) -> None:
    summary = ctx.client.get("/api/v1/admin/health/summary")
    assert summary.status_code == 200
    body = summary.json()
    assert body["code"] == 0
    data = body["data"]
    assert {"env", "modelProvider", "sessionStore", "toolCount", "guardDefaultClass"} <= set(data)
    assert data["toolCount"] == 7
    assert "apiKey" not in data and "api_key" not in data

    tools = ctx.client.get("/api/v1/admin/tools").json()
    assert tools["code"] == 0 and isinstance(tools["data"], list) and len(tools["data"]) == 7
    for item in tools["data"]:
        assert {"name", "permission", "timeoutSeconds", "maxResultBytes", "description"} <= set(item)
        assert item["permission"] in ("READ_ONLY", "WRITE")
    by_code = next(item for item in tools["data"] if item["name"] == "rdmp_requirement_query_by_code")
    assert by_code["permission"] == "READ_ONLY"

    actuator = ctx.client.get("/actuator/health")
    assert actuator.status_code in (200, 503)
    assert actuator.json()["status"] in ("UP", "DOWN")
    health = ctx.client.get("/health")
    assert health.status_code in (200, 503)
    assert "dependencies" in health.json()
