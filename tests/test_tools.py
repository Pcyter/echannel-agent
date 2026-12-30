"""对话工具层测试（ToolRunner：授权、严格参数、query_by_code、写前查重、诊断）。"""

from __future__ import annotations

from dataclasses import replace

from pyagent.config import Settings
from pyagent.runtime.tools import ToolRunner


def _settings() -> Settings:
    base = Settings.from_env(env_file=None)
    return replace(
        base,
        model_provider="mock",
        session_store="memory",
        conversation_store="memory",
        rdmp_base_url="http://127.0.0.1:9",
    )


class FakeRdmp:
    def __init__(self, get_map=None, post_map=None):
        self.get_map = get_map or {}
        self.post_map = post_map or {}
        self.calls: list[tuple[str, str, object]] = []

    def get(self, path, params=None):
        self.calls.append(("GET", path, params))
        handler = self.get_map.get(path)
        if handler is None:
            return 404, {"code": 1001, "message": "需求不存在"}
        return handler(params)

    def post(self, path, json=None):
        self.calls.append(("POST", path, json))
        handler = self.post_map.get(path)
        if handler is None:
            return 404, {"code": 1001, "message": "需求不存在"}
        return handler(json)

    def close(self):
        pass


def test_write_tool_denied_by_default_and_catalog_out() -> None:
    fake = FakeRdmp()
    runner = ToolRunner(_settings(), allowed_tools=[], user_id="u1", trace_id="t1", rdmp=fake)
    denied = runner.execute("rdmp_requirement_create", {"title": "登录失败重试"})
    assert denied.ok is False and denied.error_code == "ToolNotAllowed"
    assert denied.requires_authorization is True
    assert "需要先授权" in denied.content
    assert fake.calls == []

    unknown = runner.execute("rdmp_project_create", {})
    assert unknown.error_code == "ToolNotAllowed" and fake.calls == []


def test_strict_argument_binding() -> None:
    fake = FakeRdmp()
    runner = ToolRunner(
        _settings(),
        allowed_tools=["rdmp_requirement_approve"],
        user_id="u1",
        trace_id="t1",
        rdmp=fake,
    )
    assert runner.execute("rdmp_requirement_query", {"foo": "bar"}).error_code == "ToolCallInvalid"
    assert runner.execute("rdmp_requirement_approve", {"id": "abc"}).error_code == "ToolCallInvalid"
    assert runner.execute("rdmp_requirement_query", "not-a-dict").error_code == "ToolCallInvalid"
    assert fake.calls == []


def test_query_by_code_requires_identity_and_handles_miss() -> None:
    def get_requirements(params):
        if params and params.get("reqCode") == "REQ-20261230-0001":
            return 200, {
                "code": 0,
                "data": {
                    "total": 1,
                    "records": [
                        {
                            "id": 7,
                            "reqCode": "REQ-20261230-0001",
                            "title": "登录失败重试",
                            "status": "DRAFT",
                            "version": 1,
                        }
                    ],
                },
            }
        return 200, {"code": 0, "data": {"total": 0, "records": []}}

    fake = FakeRdmp(get_map={"/api/v1/requirements": get_requirements})
    no_identity = ToolRunner(_settings(), allowed_tools=[], user_id=None, trace_id=None, rdmp=fake)
    unauthorized = no_identity.execute(
        "rdmp_requirement_query_by_code", {"reqCode": "REQ-20261230-0001"}
    )
    assert unauthorized.error_code == "ToolNotAuthorized" and fake.calls == []

    runner = ToolRunner(_settings(), allowed_tools=[], user_id="u1", trace_id="t1", rdmp=fake)
    hit = runner.execute("rdmp_requirement_query_by_code", {"reqCode": "REQ-20261230-0001"})
    assert hit.ok is True
    assert hit.data == {
        "id": 7,
        "reqCode": "REQ-20261230-0001",
        "title": "登录失败重试",
        "status": "DRAFT",
        "version": 1,
    }
    miss = runner.execute("rdmp_requirement_query_by_code", {"reqCode": "REQ-20261230-9999"})
    assert miss.ok is True and "0 条" in miss.content and "未找到" in miss.content


def test_reject_requires_opinion_and_approve_three_step() -> None:
    def get_requirements(params):
        return 200, {
            "code": 0,
            "data": {
                "total": 1,
                "records": [
                    {
                        "id": 9,
                        "reqCode": "REQ-20261230-0009",
                        "title": "登录失败重试",
                        "status": "REVIEWING",
                        "version": 3,
                    }
                ],
            },
        }

    def post_transitions(payload):
        return 200, {
            "code": 0,
            "data": {
                "id": 9,
                "reqCode": "REQ-20261230-0009",
                "status": "SCHEDULED" if payload.get("action") == "approve" else "REJECTED",
                "version": 4,
            },
        }

    fake = FakeRdmp(
        get_map={"/api/v1/requirements": get_requirements},
        post_map={"/api/v1/requirements/9/transitions": post_transitions},
    )
    runner = ToolRunner(
        _settings(),
        allowed_tools=["rdmp_requirement_approve", "rdmp_requirement_reject"],
        user_id="alice",
        trace_id="t1",
        rdmp=fake,
    )
    missing = runner.execute("rdmp_requirement_reject", {"reqCode": "REQ-20261230-0009"})
    assert missing.error_code == "NeedClarification" and not [c for c in fake.calls if c[0] == "POST"]

    approved = runner.execute("rdmp_requirement_approve", {"reqCode": "REQ-20261230-0009"})
    assert approved.ok is True and approved.data["status"] == "SCHEDULED"
    assert "已审批通过" in approved.content and "SCHEDULED" in approved.content
    post_calls = [c for c in fake.calls if c[0] == "POST"]
    assert post_calls and post_calls[0][2] == {"action": "approve", "remark": "对话审批通过", "version": 3}

    # 已排期后再审批：幂等返回「该操作已完成」，不再发起流转
    fake.get_map["/api/v1/requirements"] = lambda params: (
        200,
        {
            "code": 0,
            "data": {
                "total": 1,
                "records": [
                    {
                        "id": 9,
                        "reqCode": "REQ-20261230-0009",
                        "title": "登录失败重试",
                        "status": "SCHEDULED",
                        "version": 4,
                    }
                ],
            },
        },
    )
    before_posts = len([c for c in fake.calls if c[0] == "POST"])
    duplicate = runner.execute("rdmp_requirement_approve", {"reqCode": "REQ-20261230-0009"})
    assert duplicate.ok is True and "该操作已完成" in duplicate.content
    assert len([c for c in fake.calls if c[0] == "POST"]) == before_posts


def test_create_defaults_reviewer_and_duplicate_check() -> None:
    def post_requirements(payload):
        return 200, {
            "code": 0,
            "data": {
                "id": 11,
                "reqCode": "REQ-20261230-0011",
                "title": payload.get("title"),
                "status": "DRAFT",
                "version": 1,
            },
        }

    fake = FakeRdmp(
        get_map={"/api/v1/requirements": lambda params: (200, {"code": 0, "data": {"total": 0, "records": []}})},
        post_map={"/api/v1/requirements": post_requirements},
    )
    runner = ToolRunner(
        _settings(),
        allowed_tools=["rdmp_requirement_create"],
        user_id="reporter",
        trace_id="t1",
        rdmp=fake,
    )
    created = runner.execute("rdmp_requirement_create", {"title": "登录失败重试"})
    assert created.ok is True and "已新增需求" in created.content
    post_payload = [c for c in fake.calls if c[0] == "POST"][0][2]
    assert post_payload["reviewer"] == "reporter"

    fake.get_map["/api/v1/requirements"] = lambda params: (
        200,
        {
            "code": 0,
            "data": {
                "total": 1,
                "records": [
                    {
                        "id": 11,
                        "reqCode": "REQ-20261230-0011",
                        "title": "登录失败重试",
                        "status": "DRAFT",
                        "version": 1,
                    }
                ],
            },
        },
    )
    before_posts = len([c for c in fake.calls if c[0] == "POST"])
    duplicate = runner.execute("rdmp_requirement_create", {"title": "登录失败重试"})
    assert duplicate.ok is True and "该操作已完成" in duplicate.content
    assert len([c for c in fake.calls if c[0] == "POST"]) == before_posts


def test_query_empty_diagnostics_and_demo_tools() -> None:
    fake = FakeRdmp(
        get_map={"/api/v1/requirements": lambda params: (200, {"code": 0, "data": {"total": 0, "records": []}})}
    )
    runner = ToolRunner(_settings(), allowed_tools=[], user_id="u1", trace_id="t1", rdmp=fake)
    by_code = runner.execute("rdmp_requirement_query", {"reqCode": "REQ-20261230-8888"})
    assert by_code.ok is True and "查不到" in by_code.content
    by_condition = runner.execute("rdmp_requirement_query", {"status": "DRAFT", "priority": "P0"})
    assert by_condition.ok is True and "放宽条件" in by_condition.content

    snapshot = runner.execute("read_config_snapshot", {})
    assert snapshot.ok is True and snapshot.data["modelProvider"] == "mock"
    summary = runner.execute("summarize_log", {})
    assert summary.ok is True and "运行事件" in summary.content
