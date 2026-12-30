"""对话运行时测试：守护链、模型网关、人设过滤、对话契约/SSE/幂等/解构。"""

from __future__ import annotations

import json
from dataclasses import replace
from types import SimpleNamespace
from typing import ClassVar

import pytest
from fastapi.testclient import TestClient

from pyagent.config import Settings
from pyagent.main import create_internal_app
from pyagent.runtime.agent import AgentRuntime, clamp_iterations
from pyagent.runtime.decomposition import decompose_query_result
from pyagent.runtime.guard import check_text, mask_text
from pyagent.runtime.model_gateway import (
    ChatMessage,
    GuardedModelGateway,
    ModelOutputIncomplete,
    ModelResponse,
    ToolCall,
    UsageInfo,
)
from pyagent.runtime.persona import filter_user_text
from pyagent.runtime.streaming import split_answer_chunks
from pyagent.runtime.tools import ToolResult
from pyagent.state import build_state


def _settings(**overrides) -> Settings:
    base = Settings.from_env(env_file=None)
    defaults = dict(
        model_provider="mock",
        session_store="memory",
        conversation_store="memory",
        rdmp_base_url="http://127.0.0.1:9",
        rdmp_db_url="mysql://127.0.0.1:3306/rdmpdb",
    )
    defaults.update(overrides)
    return replace(base, **{k: v for k, v in defaults.items() if k in base.__dataclass_fields__})


@pytest.fixture(scope="module")
def chat_ctx():
    settings = _settings()
    state = build_state(settings)
    app = create_internal_app(settings, state)
    with TestClient(app) as client:
        yield SimpleNamespace(client=client, settings=settings, state=state)


def test_mask_text_covers_sensitive_categories() -> None:
    raw = (
        "手机13812345678 身份证110101199003071234 银行卡6222021234567890123 "
        "JWT eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc123def456 "
        "邮箱alice@example.com 内网IP 192.168.1.20 Bearer abcdef1234567890 "
        "accessKey=ABC1234567890XYZ"
    )
    masked = mask_text(raw)
    assert "138****5678" in masked
    assert "13812345678" not in masked
    assert "110101199003071234" not in masked
    assert "6222021234567890123" not in masked
    assert "eyJhbGciOiJIUzI1NiJ9" not in masked
    assert "alice@example.com" not in masked and "a***@example.com" in masked
    assert "192.168.1.20" not in masked
    assert "Bearer ***" in masked
    assert "ABC1234567890XYZ" not in masked
    pem = "-----BEGIN RSA PRIVATE KEY-----\nMIIEfake\n-----END RSA PRIVATE KEY-----"
    assert "[已脱敏私钥]" in mask_text(pem)


def test_guard_levels_and_payload_limit() -> None:
    secret = check_text("apiKey=sk-abcdef1234567890", max_payload_bytes=32768)
    assert not secret.allowed and secret.category == "secret"
    assert "不会外发或保存" in secret.user_message

    huge = check_text("评测长文本" * 12000, max_payload_bytes=32768)
    assert not huge.allowed and huge.category == "payload_too_large"
    assert "疑似密钥" not in huge.user_message

    phone = check_text("我的手机号是13812345678", max_payload_bytes=32768)
    assert phone.allowed and "138****5678" in phone.masked


def test_mock_gateway_echoes_masked_summary() -> None:
    gateway = GuardedModelGateway(_settings())
    response = gateway.chat([ChatMessage(role="user", content="我的手机是13812345678")])
    assert "[MOCK]" in response.content
    assert "138****5678" in response.content
    assert "13812345678" not in response.content
    assert response.usage.prompt_tokens > 0 and response.usage.completion_tokens > 0
    assert response.usage.model == "mock"


def test_gateway_truncation_retry_and_usage() -> None:
    settings = _settings(
        model_provider="newland",
        newland_base_url="http://example.invalid",
        newland_model="m",
        model_max_tokens=4096,
        newland_retry_max_tokens=16384,
        newland_retry_budget_ms=90000,
    )
    gateway = GuardedModelGateway(settings)
    calls: list[int] = []

    def fake_call(provider, messages, tools, max_tokens):
        calls.append(max_tokens)
        if len(calls) == 1:
            return "", [], "max_tokens", 100, 4096
        return "完整回答", [], "end_turn", 100, 1600

    gateway._langchain_call = fake_call  # type: ignore[method-assign]
    response = gateway.chat([ChatMessage(role="user", content="你好")])
    assert calls == [4096, 16384]
    assert response.content == "完整回答"
    assert response.usage.completion_tokens == 4096 + 1600

    gateway2 = GuardedModelGateway(settings)
    gateway2._langchain_call = lambda provider, messages, tools, max_tokens: ("", [], "max_tokens", 10, 500)  # type: ignore[method-assign]
    with pytest.raises(ModelOutputIncomplete) as excinfo:
        gateway2.chat([ChatMessage(role="user", content="你好")])
    assert excinfo.value.reason == "TRUNCATED"
    assert excinfo.value.usage.completion_tokens >= 1000

    gateway3 = GuardedModelGateway(settings)
    gateway3._langchain_call = lambda provider, messages, tools, max_tokens: ("", [], "end_turn", 10, 0)  # type: ignore[method-assign]
    with pytest.raises(ModelOutputIncomplete) as excinfo3:
        gateway3.chat([ChatMessage(role="user", content="你好")])
    assert excinfo3.value.reason == "EMPTY"


def test_langchain_call_uses_sdk_compatible_timeout_fields(monkeypatch) -> None:
    import langchain_anthropic
    import langchain_openai

    captured: dict[str, dict] = {}

    class FakeClient:
        def __init__(self, tag: str, **kwargs):
            captured[tag] = kwargs

        def bind_tools(self, tools):
            return self

        def invoke(self, messages):
            return SimpleNamespace(content="ok", tool_calls=[], response_metadata={}, usage_metadata={})

    class FakeAnthropic(FakeClient):
        model_fields: ClassVar[dict[str, None]] = {"default_request_timeout": None}

        def __init__(self, **kwargs):
            super().__init__("anthropic", **kwargs)

    class FakeOpenAI(FakeClient):
        model_fields: ClassVar[dict[str, None]] = {"request_timeout": None}

        def __init__(self, **kwargs):
            super().__init__("openai", **kwargs)

    monkeypatch.setattr(langchain_anthropic, "ChatAnthropic", FakeAnthropic)
    monkeypatch.setattr(langchain_openai, "ChatOpenAI", FakeOpenAI)

    messages = [ChatMessage(role="user", content="你好")]
    newland = GuardedModelGateway(
        _settings(
            model_provider="newland",
            newland_base_url="http://example.invalid",
            newland_auth_token="dummy-token",
        )
    )
    assert newland._langchain_call(newland.provider, messages, None, 4096)[0] == "ok"
    assert "default_request_timeout" in captured["anthropic"]
    assert "timeout" not in captured["anthropic"]
    assert type(captured["anthropic"]["default_request_timeout"]).__name__ == "Timeout"

    dashscope = GuardedModelGateway(_settings(model_provider="dashscope", dashscope_api_key="dummy-key"))
    assert dashscope._langchain_call(dashscope.provider, messages, None, 4096)[0] == "ok"
    assert "request_timeout" in captured["openai"]
    assert "timeout" not in captured["openai"]

    FakeAnthropic.model_fields = {"timeout": None}  # 旧版 SDK 回退
    newland._langchain_call(newland.provider, messages, None, 4096)
    assert "timeout" in captured["anthropic"]
    assert "default_request_timeout" not in captured["anthropic"]


def test_clamp_iterations_and_persona_filter() -> None:
    assert clamp_iterations(None) == 8
    assert clamp_iterations(0) == 1
    assert clamp_iterations(32) == 16
    assert clamp_iterations(5) == 5
    filtered = filter_user_text("workflowId ToolNotAllowed rdmp_requirement_create agent.session X-User-Id")
    for term in ("workflowId", "ToolNotAllowed", "rdmp_requirement_create", "agent.session", "X-User-Id"):
        assert term not in filtered
    assert "流程编号" in filtered


def test_chat_basic_contract(chat_ctx) -> None:
    resp = chat_ctx.client.post(
        "/api/v1/chat",
        headers={"X-User-Id": "u-contract", "X-Trace-Id": "trace-contract"},
        json={"sessionId": "s-contract", "input": "你好"},
    )
    assert resp.status_code == 200
    assert resp.headers.get("x-trace-id") == "trace-contract"
    body = resp.json()
    assert body["code"] == 0 and body["message"] == "ok" and body["traceId"] == "trace-contract"
    data = body["data"]
    for key in (
        "sessionId",
        "taskId",
        "text",
        "evidence",
        "confidence",
        "actions",
        "usage",
        "degraded",
        "degradeReason",
        "status",
        "steps",
        "clarification",
    ):
        assert key in data, f"缺少字段 {key}"
    assert data["status"] == "COMPLETED"
    assert data["degraded"] is False
    assert "[MOCK]" in data["text"]
    assert 1 <= len(data["steps"]) <= 5
    assert all(len(step) <= 20 for step in data["steps"])


def test_chat_validation_errors(chat_ctx) -> None:
    empty = chat_ctx.client.post("/api/v1/chat", json={"sessionId": "s-val", "input": "   "})
    assert empty.status_code == 400 and empty.json()["code"] == 400
    too_long = chat_ctx.client.post(
        "/api/v1/chat", json={"sessionId": "s-val", "input": "长" * 20001}
    )
    assert too_long.status_code == 400
    body = too_long.json()
    assert body["code"] == 400 and "不得超过" in body["message"]
    missing = chat_ctx.client.post("/api/v1/chat", json={"input": "你好"})
    assert missing.status_code == 400 and missing.json()["code"] == 400
    # 流式请求在建立 SSE 前以 400 返回
    stream_bad = chat_ctx.client.post(
        "/api/v1/chat/stream", json={"sessionId": "s-val", "input": "   "}
    )
    assert stream_bad.status_code == 400
    assert "text/event-stream" not in (stream_bad.headers.get("content-type") or "")


def test_chat_secret_blocks_and_is_not_persisted(chat_ctx) -> None:
    resp = chat_ctx.client.post(
        "/api/v1/chat",
        headers={"X-User-Id": "user-secret", "X-Trace-Id": "trace-secret"},
        json={"sessionId": "s-secret", "input": "请帮我看下 apiKey=sk-abcdef1234567890 这个配置"},
    )
    data = resp.json()["data"]
    assert data["degraded"] is True and data["status"] == "DEGRADED"
    assert "拦截" in data["text"] and "不会外发" in data["text"]
    assert "[MOCK]" not in data["text"]
    history = chat_ctx.client.get(
        "/api/v1/conversations?limit=20", headers={"X-User-Id": "user-secret"}
    ).json()["data"]
    assert history["available"] is True and history["items"] == []
    detail = chat_ctx.client.get(
        "/api/v1/conversations/s-secret", headers={"X-User-Id": "user-secret"}
    )
    assert detail.status_code == 404


def test_chat_phone_is_masked_everywhere(chat_ctx) -> None:
    resp = chat_ctx.client.post(
        "/api/v1/chat",
        headers={"X-User-Id": "user-phone"},
        json={"sessionId": "s-phone", "input": "我的手机号是13812345678，帮我记一下"},
    )
    data = resp.json()["data"]
    assert "138****5678" in data["text"]
    assert "13812345678" not in data["text"]
    detail = chat_ctx.client.get(
        "/api/v1/conversations/s-phone", headers={"X-User-Id": "user-phone"}
    ).json()["data"]
    assert "138****5678" in detail["turns"][-1]["user"]
    assert "13812345678" not in json.dumps(detail, ensure_ascii=False)


def test_chat_pending_turn_replay(chat_ctx) -> None:
    headers = {"X-User-Id": "user-pending"}
    long_input = "长" * 12000  # 12000 字符 ≤ 20000 上限，UTF-8 36000 字节 > 32KB 出网上限
    first = chat_ctx.client.post(
        "/api/v1/chat", headers=headers, json={"sessionId": "s-pending", "input": long_input}
    ).json()["data"]
    assert first["degraded"] is True
    replay = chat_ctx.client.post(
        "/api/v1/chat", headers=headers, json={"sessionId": "s-pending", "input": "继续"}
    ).json()["data"]
    assert replay["degraded"] is True
    assert "有什么可以帮您" not in replay["text"]
    normal = chat_ctx.client.post(
        "/api/v1/chat", headers=headers, json={"sessionId": "s-pending", "input": "你好"}
    ).json()["data"]
    assert normal["degraded"] is False
    session = chat_ctx.state.session_store.get("user-pending", "s-pending")
    assert session is not None and session.pending_turn is None
    # 无待续轮时“继续”明确说明
    none_pending = chat_ctx.client.post(
        "/api/v1/chat", headers=headers, json={"sessionId": "s-pending", "input": "继续"}
    ).json()["data"]
    assert "没有待续" in none_pending["text"] or "没有需要续跑" in none_pending["text"]


def test_chat_idempotency_and_stream(chat_ctx) -> None:
    headers = {"X-User-Id": "user-idem", "X-Task-Id": "T-IDEM-1"}
    first = chat_ctx.client.post(
        "/api/v1/chat", headers=headers, json={"sessionId": "s-idem", "input": "第一句话"}
    ).json()["data"]
    second = chat_ctx.client.post(
        "/api/v1/chat", headers=headers, json={"sessionId": "s-idem", "input": "第二句话不同"}
    ).json()["data"]
    assert second["text"] == first["text"]

    stream_headers = {"X-User-Id": "user-stream", "X-Task-Id": "S-IDEM-1", "Accept": "text/event-stream"}
    stream_resp = chat_ctx.client.post(
        "/api/v1/chat/stream",
        headers=stream_headers,
        json={"sessionId": "s-stream", "input": "你好"},
    )
    assert stream_resp.status_code == 200
    assert "text/event-stream" in (stream_resp.headers.get("content-type") or "")
    raw = stream_resp.text
    assert "event: thinking" in raw and "event: result" in raw
    assert '"status":"COMPLETED"' in raw
    cached = chat_ctx.client.post(
        "/api/v1/chat/stream",
        headers=stream_headers,
        json={"sessionId": "s-stream", "input": "换一句"},
    )
    assert cached.status_code == 200
    assert "text/event-stream" in (cached.headers.get("content-type") or "")
    assert "event: result" in cached.text
    assert "event: thinking" not in cached.text
    assert "event: answer" not in cached.text


def _parse_sse(raw: str) -> list[tuple[str, dict]]:
    frames: list[tuple[str, dict]] = []
    for block in raw.split("\n\n"):
        event = None
        data_lines: list[str] = []
        for line in block.split("\n"):
            if line.startswith("event:"):
                event = line[len("event:"):].strip()
            elif line.startswith("data:"):
                data_lines.append(line[len("data:"):].strip())
        if event and data_lines:
            frames.append((event, json.loads("\n".join(data_lines))))
    return frames


def test_answer_chunk_splitter_roundtrip() -> None:
    cases = [
        "",
        "你好。",
        "第一句话。第二句话，还有第三句！",
        "这是一段没有标点且超长的连续文字" * 5,
        "短文本\n换行后继续写一段更长的内容，确保切块按边界进行。",
    ]
    for text in cases:
        chunks = split_answer_chunks(text)
        assert "".join(chunks) == text
        assert all(chunks)
        assert all(len(chunk) <= 24 for chunk in chunks)
    assert split_answer_chunks("") == []
    assert len(split_answer_chunks("第一句话。第二句话，还有第三句！")) > 1


def test_chat_stream_answer_deltas_align_with_result(chat_ctx) -> None:
    headers = {"X-User-Id": "user-answer", "X-Task-Id": "S-ANSWER-1", "Accept": "text/event-stream"}
    resp = chat_ctx.client.post(
        "/api/v1/chat/stream", headers=headers, json={"sessionId": "s-answer", "input": "你好"}
    )
    assert resp.status_code == 200
    frames = _parse_sse(resp.text)
    events = [name for name, _ in frames]
    assert "thinking" in events and "answer" in events and events.count("result") == 1
    assert events.index("answer") < events.index("result")
    answer_deltas = [data["delta"] for name, data in frames if name == "answer"]
    assert len(answer_deltas) > 1
    result = next(data for name, data in frames if name == "result")
    assert "".join(answer_deltas) == result["text"]
    assert "rdmp_" not in result["text"] and "ToolNotAllowed" not in result["text"]
    assert {"text", "status", "steps", "usage", "confidence", "evidence", "actions", "degraded", "degradeReason"} <= set(result)

    sensitive = chat_ctx.client.post(
        "/api/v1/chat/stream",
        headers={"X-User-Id": "user-answer-pii", "Accept": "text/event-stream"},
        json={"sessionId": "s-answer-pii", "input": "我的手机号是13812345678"},
    )
    pii_frames = _parse_sse(sensitive.text)
    pii_answer = "".join(data["delta"] for name, data in pii_frames if name == "answer")
    assert "13812345678" not in pii_answer
    assert pii_answer == next(data for name, data in pii_frames if name == "result")["text"]


def test_agent_native_tool_call_flow(monkeypatch) -> None:
    settings = _settings()

    class FakeGateway:
        def __init__(self) -> None:
            self.calls = 0

        def chat(self, messages, tools=None, **kwargs):
            self.calls += 1
            assert tools and any(tool["name"] == "rdmp_requirement_query" for tool in tools)
            if self.calls == 1:
                return ModelResponse(
                    content="",
                    tool_calls=[
                        ToolCall(id="call_1", name="rdmp_requirement_query", arguments={"keyword": "登录"})
                    ],
                    finish_reason="tool_calls",
                    usage=UsageInfo(prompt_tokens=5, completion_tokens=5, model="fake"),
                )
            return ModelResponse(
                content="查询到 1 条需求，登录失败重试处于草稿状态。",
                finish_reason="stop",
                usage=UsageInfo(prompt_tokens=5, completion_tokens=10, model="fake"),
            )

    class FakeRunner:
        def __init__(self, *args, **kwargs) -> None:
            self.closed = False

        def execute(self, name, arguments):
            assert name == "rdmp_requirement_query" and arguments == {"keyword": "登录"}
            return ToolResult(
                name=name,
                ok=True,
                content="共 1 条需求。",
                data={
                    "total": 1,
                    "records": [
                        {
                            "reqCode": "REQ-20261230-0001",
                            "title": "登录失败重试",
                            "status": "DRAFT",
                            "version": 1,
                        }
                    ],
                },
            )

        def close(self) -> None:
            self.closed = True

    monkeypatch.setattr("pyagent.runtime.agent.ToolRunner", FakeRunner)
    gateway = FakeGateway()
    runtime = AgentRuntime(settings, SimpleNamespace(model_gateway=gateway))
    outcome = runtime.run_turn(
        user_id="u-tool",
        session_id="s-tool",
        input_text="查一下登录需求",
        allowed_tools=[],
        max_iterations=3,
        history_pairs=[],
    )
    assert outcome.status == "COMPLETED" and outcome.degraded is False
    assert "查询到 1 条需求" in outcome.text
    assert gateway.calls == 2
    assert outcome.evidence and outcome.evidence[0]["source"] == "rdmp_requirement_query"
    assert outcome.usage.prompt_tokens == 10 and outcome.usage.completion_tokens == 15
    assert 1 <= len(outcome.steps) <= 5 and all(len(step) <= 20 for step in outcome.steps)


def test_agent_unauthorized_write_degrades(monkeypatch) -> None:
    settings = _settings()

    class FakeGateway:
        def chat(self, messages, tools=None, **kwargs):
            return ModelResponse(
                content="",
                tool_calls=[
                    ToolCall(id="call_1", name="rdmp_requirement_create", arguments={"title": "登录失败重试"})
                ],
                finish_reason="tool_calls",
                usage=UsageInfo(prompt_tokens=5, completion_tokens=5, model="fake"),
            )

    class FakeRunner:
        def __init__(self, *args, **kwargs) -> None:
            pass

        def execute(self, name, arguments):
            return ToolResult(
                name=name,
                ok=False,
                error_code="ToolNotAllowed",
                internal_reason="ToolNotAllowed / 授权",
                requires_authorization=True,
                content="这项操作会修改数据，需要先授权。请勾选相应授权项后重试，本次未执行任何写入。",
            )

        def close(self) -> None:
            pass

    monkeypatch.setattr("pyagent.runtime.agent.ToolRunner", FakeRunner)
    runtime = AgentRuntime(settings, SimpleNamespace(model_gateway=FakeGateway()))
    outcome = runtime.run_turn(
        user_id="u-tool",
        session_id="s-tool-2",
        input_text="帮我新建需求：登录失败重试",
        allowed_tools=[],
        max_iterations=3,
        history_pairs=[],
    )
    assert outcome.degraded is True and outcome.status == "DEGRADED"
    assert outcome.degrade_reason == "需要授权"
    assert "需要先授权" in outcome.text
    assert "ToolNotAllowed" not in outcome.text


def test_decomposition_filters_fabricated_items_and_falls_back() -> None:
    records = [
        {"reqCode": "REQ-20261230-0001", "title": "登录失败重试", "status": "DRAFT"},
        {"reqCode": "REQ-20261230-0002", "title": "对账优化", "status": "REVIEWING"},
    ]
    payload = {
        "summary": "两条需求均涉及基础体验",
        "items": [
            {
                "reqCode": "REQ-20261230-0001",
                "title": "登录失败重试",
                "objective": "提升登录稳定性",
                "subtasks": ["定位失败原因"],
                "acceptanceCriteria": ["可正常登录"],
                "risks": ["回归范围"],
                "impactScope": "登录模块",
            },
            {
                "reqCode": "REQ-99999999-9999",
                "title": "编造需求",
                "objective": "x",
            },
        ],
        "crossCutting": {"themes": ["稳定性"], "dependencies": [], "suggestedNextSteps": ["排期评审"]},
    }

    class FakeGateway:
        def __init__(self, content: str) -> None:
            self.content = content
            self.calls = 0

        def chat(self, messages, **kwargs):
            self.calls += 1
            return ModelResponse(
                content=self.content,
                usage=UsageInfo(prompt_tokens=10, completion_tokens=20, latency_ms=5, model="fake"),
            )

    settings = _settings()
    state = SimpleNamespace(model_gateway=FakeGateway(json.dumps(payload, ensure_ascii=False)))
    result = decompose_query_result(
        settings,
        state,
        records=records,
        query_total=2,
        user_input="查询需求",
        trace_id="trace-dec",
    )
    assert result.ok is True
    assert "REQ-20261230-0001" in result.markdown
    assert "REQ-99999999-9999" not in result.markdown
    assert "编造需求" not in result.markdown
    assert "结构化拆解" in result.markdown
    assert result.usage.completion_tokens == 20

    state_bad = SimpleNamespace(model_gateway=FakeGateway("这不是 JSON"))
    result_bad = decompose_query_result(
        settings,
        state_bad,
        records=records,
        query_total=2,
        user_input="查询需求",
        trace_id="trace-dec",
    )
    assert result_bad.ok is False
    assert "结构化拆解未完成" in result_bad.failure_note and "trace-dec" in result_bad.failure_note

    disabled = replace(settings, decomposition_enabled=False)
    state_disabled = SimpleNamespace(model_gateway=FakeGateway("{}"))
    result_disabled = decompose_query_result(
        disabled,
        state_disabled,
        records=records,
        query_total=2,
        user_input="查询需求",
        trace_id="trace-dec",
    )
    assert result_disabled.ok is False
    assert state_disabled.model_gateway.calls == 0
