"""RDMP 冒烟测试（移植 scripts/smoke-rdmp.sh 断言，httpx + pytest）。

前置：MySQL 可用且已按 scripts/mysql/01→04 初始化 rdmpdb。
使用 SMOKE_ 前缀数据作为幂等 fixture，用例开始/结束都会清理。
"""

from __future__ import annotations

import re
from typing import Any

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import text

from pyagent.config import Settings
from pyagent.main import create_internal_app
from pyagent.rdmp.db import session_scope
from pyagent.state import build_state

SMOKE_TITLE_PREFIX = "SMOKE_"
SMOKE_DICT_CODE = "SMOKE_T"
REQ_CODE_RE = re.compile(r"^REQ-[0-9]{8}-[0-9]{4}$")


def _cleanup_smoke_data() -> None:
    with session_scope() as session:
        ids = [
            row[0]
            for row in session.execute(
                text("SELECT id FROM t_req_requirement WHERE title LIKE :p"),
                {"p": SMOKE_TITLE_PREFIX + "%"},
            ).all()
        ]
        for rid in ids:
            session.execute(text("DELETE FROM t_req_history WHERE requirement_id = :id"), {"id": rid})
            session.execute(text("DELETE FROM t_req_comment WHERE requirement_id = :id"), {"id": rid})
        session.execute(
            text("DELETE FROM t_req_requirement WHERE title LIKE :p"), {"p": SMOKE_TITLE_PREFIX + "%"}
        )
        session.execute(
            text("DELETE FROM t_sys_dict_item WHERE item_code = :code"), {"code": SMOKE_DICT_CODE}
        )


@pytest.fixture(scope="module")
def client() -> Any:
    settings = Settings.from_env()
    app = create_internal_app(settings, build_state(settings))
    with TestClient(app) as test_client:
        yield test_client


@pytest.fixture(scope="module", autouse=True)
def smoke_fixture():
    _cleanup_smoke_data()
    yield
    _cleanup_smoke_data()


def _body(resp) -> dict[str, Any]:
    data = resp.json()
    assert isinstance(data, dict), f"响应不是 JSON 对象: {resp.text}"
    return data


def assert_code(resp, expected: int, *, http_status: int | None = None) -> dict[str, Any]:
    body = _body(resp)
    assert body.get("code") == expected, (
        f"期望 code={expected} 实际 {body.get('code')} message={body.get('message')}"
    )
    if http_status is not None:
        assert resp.status_code == http_status, f"期望 HTTP {http_status} 实际 {resp.status_code}"
    return body


def test_rdmp_smoke(client: TestClient) -> None:
    # 0. 健康检查
    health = client.get("/actuator/health")
    assert health.status_code == 200 and health.json().get("status") == "UP"

    base = "/api/v1/requirements"
    reporter = {"X-User-Id": "smoke_reporter"}
    reviewer = {"X-User-Id": "smoke_reviewer"}
    dev = {"X-User-Id": "smoke_dev"}

    # 1. 创建与主链
    stats_before = assert_code(client.get(f"{base}/stats"), 0)["data"].get("CLOSED", 0)

    created = client.post(
        base,
        headers=reporter,
        json={"title": "SMOKE_req", "reviewer": "smoke_reviewer"},
    )
    body = assert_code(created, 0)
    rid = body["data"]["id"]
    assert rid is not None
    assert body["data"]["status"] == "DRAFT"
    assert body["data"]["version"] == 1

    detail = assert_code(client.get(f"{base}/{rid}"), 0)
    req_code = detail["data"]["requirement"]["reqCode"]
    assert REQ_CODE_RE.match(req_code), f"编号格式异常: {req_code}"

    def step(action: str, headers: dict[str, str], expected_status: str, version: int) -> int:
        resp = client.post(
            f"{base}/{rid}/transitions",
            headers=headers,
            json={"action": action, "version": version, "remark": "smoke"},
        )
        payload = assert_code(resp, 0)
        assert payload["data"]["status"] == expected_status, (
            f"{action} 后状态 {payload['data']['status']} ≠ {expected_status}"
        )
        return int(payload["data"]["version"])

    v = 1
    v = step("submit_review", reporter, "REVIEWING", v)

    # 非审批人审批 → 1008（必须在评审态时验证；已排期后 approve 会先命中 1002 非法流转）
    intruder = client.post(
        f"{base}/{rid}/transitions",
        headers={"X-User-Id": "intruder"},
        json={"action": "approve", "version": v},
    )
    assert_code(intruder, 1008, http_status=400)

    v = step("approve", reviewer, "SCHEDULED", v)
    v = step("start_dev", dev, "DEVELOPING", v)
    v = step("accept", dev, "ACCEPTED", v)
    v = step("close", dev, "CLOSED", v)

    detail_closed = assert_code(client.get(f"{base}/{rid}"), 0)
    assert detail_closed["data"]["requirement"]["acceptDate"], "accept_date 为空"

    cancel_terminal = client.post(
        f"{base}/{rid}/transitions",
        headers={"X-User-Id": "smoke"},
        json={"action": "cancel", "version": v},
    )
    assert_code(cancel_terminal, 1002, http_status=400)

    # 2. 评论与历史
    comment = client.post(
        f"{base}/{rid}/comments",
        headers={"X-User-Id": "smoke"},
        json={"content": "smoke comment"},
    )
    assert_code(comment, 0)
    history = assert_code(client.get(f"{base}/{rid}/history"), 0)["data"]
    assert len(history) >= 6, f"历史条数 {len(history)}"
    actions = {item["action"] for item in history}
    assert {"CREATE", "TRANSITION", "COMMENT"} <= actions

    # 3. 统计（全局 8 状态口径）
    stats = assert_code(client.get(f"{base}/stats"), 0)["data"]
    assert len(stats) == 8, f"统计返回 {len(stats)} 个键"
    assert stats.get("CLOSED", 0) == stats_before + 1

    # 4. 字典
    items = assert_code(client.get("/api/v1/dicts/REQ_TYPE/items"), 0)["data"]
    assert len(items) >= 4, f"REQ_TYPE 字典项 {len(items)}"
    types = assert_code(client.get("/api/v1/dicts/types"), 0)["data"]
    assert "REQ_TYPE" in {t["dictType"] for t in types}

    created_item = client.post(
        "/api/v1/dicts/items",
        headers={"X-User-Id": "smoke"},
        json={"dictType": "REQ_TYPE", "itemCode": SMOKE_DICT_CODE, "itemLabel": "smoke-type"},
    )
    assert_code(created_item, 0)
    found = [i for i in assert_code(client.get("/api/v1/dicts/REQ_TYPE/items"), 0)["data"] if i["itemCode"] == SMOKE_DICT_CODE]
    assert found, "新增字典项未出现在列表中"
    deleted = client.delete(f"/api/v1/dicts/items/{found[0]['id']}")
    assert_code(deleted, 0)

    # 5. 校验与错误码
    missing_title = client.post(base, headers=reporter, json={"description": "no title"})
    assert_code(missing_title, 1006, http_status=400)

    not_found = client.get(f"{base}/999999999")
    assert_code(not_found, 1001, http_status=404)

    dup_item = client.post(
        "/api/v1/dicts/items",
        headers={"X-User-Id": "smoke"},
        json={"dictType": "REQ_TYPE", "itemCode": "FEATURE", "itemLabel": "dup"},
    )
    assert_code(dup_item, 1010, http_status=400)

    empty_comment = client.post(
        f"{base}/{rid}/comments", headers={"X-User-Id": "smoke"}, json={"content": "   "}
    )
    assert_code(empty_comment, 1006, http_status=400)

    # 6. 编辑成功路径（另建一条草稿需求）
    draft = assert_code(
        client.post(base, headers=reporter, json={"title": "SMOKE_edit_target"}), 0
    )["data"]
    # 乐观锁冲突（草稿状态下验证，避免终态 1007 先于 1005）
    conflict = client.put(
        f"{base}/{draft['id']}",
        headers=reporter,
        json={"version": draft["version"] + 5, "title": "SMOKE_should_not_apply"},
    )
    assert_code(conflict, 1005, http_status=400)
    updated = client.put(
        f"{base}/{draft['id']}",
        headers=reporter,
        json={"version": draft["version"], "title": "SMOKE_edited"},
    )
    updated_body = assert_code(updated, 0)["data"]
    assert updated_body["version"] == draft["version"] + 1
    assert updated_body["title"] == "SMOKE_edited"
    update_history = assert_code(client.get(f"{base}/{draft['id']}/history"), 0)["data"]
    assert any(h["action"] == "UPDATE" and h["field"] == "title" for h in update_history)

    # 7. 评论不可删除（405）
    delete_comment = client.delete(f"{base}/{rid}/comments")
    assert delete_comment.status_code == 405

    # 8. 非法流转动作
    bad_action = client.post(
        f"{base}/{draft['id']}/transitions",
        headers=reporter,
        json={"action": "approve", "version": draft["version"]},
    )
    assert_code(bad_action, 1002, http_status=400)
