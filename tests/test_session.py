"""会话/历史/槽位/幂等测试（内存实现，不依赖 Redis/MySQL）。"""

from __future__ import annotations

import time
from dataclasses import replace

import pytest

from pyagent.config import Settings
from pyagent.runtime.idempotency import IdempotencyStore, KeyedLocks
from pyagent.runtime.slots import (
    format_candidates,
    is_numeric_id,
    is_req_code,
    missing_required_fields,
    set_slot,
    user_fact_slots,
)
from pyagent.session.history import (
    ConversationTitleError,
    MemoryHistoryStore,
    default_title_from_user_text,
    prompt_history_from_detail,
)
from pyagent.session.store import MemorySessionStore, SessionData


def _settings(**overrides) -> Settings:
    base = Settings.from_env(env_file=None)
    defaults = dict(session_store="memory", conversation_store="memory")
    defaults.update(overrides)
    return replace(base, **{k: v for k, v in defaults.items() if k in base.__dataclass_fields__})


def test_session_store_composite_key_isolation_and_keep_last() -> None:
    store = MemorySessionStore(_settings(session_store="memory", session_keep_last=20, session_ttl_minutes=120))
    now = time.time()
    store.save(SessionData(user_id="u1", session_id="s1", created_at=now, updated_at=now))
    assert store.get("u1", "s1") is not None
    assert store.get("u2", "s1") is None

    turns = [{"ts": i, "user": f"q{i}", "assistant": {"text": f"a{i}"}} for i in range(25)]
    store.save(SessionData(user_id="u1", session_id="s2", created_at=now, updated_at=now, turns=turns))
    saved = store.get("u1", "s2")
    assert saved is not None and len(saved.turns) == 20
    assert saved.turns[0]["user"] == "q5" and saved.turns[-1]["user"] == "q24"

    # TTL：过期后读取为 None
    store2 = MemorySessionStore(_settings(session_store="memory", session_ttl_minutes=1))
    store2.save(SessionData(user_id="u1", session_id="s3", created_at=now - 500, updated_at=now))
    store2._items[("u1", "s3")].updated_at = now - 120
    assert store2.get("u1", "s3") is None


def test_history_masking_titles_and_pagination() -> None:
    settings = _settings(
        conversation_store="memory",
        conversation_retention_days=7,
        conversation_max_sessions=50,
        conversation_max_turns=50,
        conversation_snippet_length=60,
    )
    store = MemoryHistoryStore(settings)
    snapshot = {
        "text": "已收到 13812345678 的反馈",
        "status": "COMPLETED",
        "confidence": "HIGH",
        "steps": ["理解你的需求"],
        "evidence": [],
        "actions": [],
        "clarification": None,
        "degraded": False,
        "degradeReason": None,
    }
    store.append_turn("u1", "s1", "我的手机号是13812345678，请帮我查一下", snapshot)
    detail = store.get_detail("u1", "s1")
    assert detail is not None and detail["turnCount"] == 1
    turn = detail["turns"][0]
    assert "138****5678" in turn["user"]
    assert "13812345678" not in turn["user"]
    assert "138****5678" in turn["assistant"]["text"]
    assert len(detail["title"]) <= 30
    assert "13812345678" not in detail["title"]

    store.append_turn("u1", "s2", "新会话问题", snapshot)
    page = store.list_sessions("u1", limit=1)
    assert page["available"] is True
    assert [item["sessionId"] for item in page["items"]] == ["s2"]
    assert page["nextBefore"] == page["items"][0]["updatedAt"]
    older = store.list_sessions("u1", limit=5, before=page["nextBefore"] + 1)
    assert {item["sessionId"] for item in older["items"]} >= {"s1", "s2"}
    # 跨用户隔离
    assert store.get_detail("u2", "s1") is None
    assert store.list_sessions("u2")["items"] == []


def test_history_rename_delete_and_snippet() -> None:
    store = MemoryHistoryStore(_settings(conversation_store="memory"))
    snapshot = {"text": "回复内容很长" * 30, "status": "COMPLETED"}
    store.append_turn("u1", "s1", "第一个问题", snapshot)
    with pytest.raises(ConversationTitleError):
        store.rename("u1", "s1", "   ")
    with pytest.raises(ConversationTitleError):
        store.rename("u1", "s1", "字" * 51)
    meta = store.rename("u1", "s1", "  渠道酬金对账  ")
    assert meta is not None and meta["title"] == "渠道酬金对账"
    detail = store.get_detail("u1", "s1")
    assert detail is not None and detail["title"] == "渠道酬金对账"
    assert detail["turns"][0]["user"] == "第一个问题"
    meta2 = store.get_detail("u1", "s1")
    assert meta2 is not None
    assert len(store.list_sessions("u1", limit=20)["items"][0]["lastSnippet"]) <= 60
    store.delete("u1", "s1")
    assert store.get_detail("u1", "s1") is None
    assert store.list_sessions("u1")["items"] == []
    # 删除幂等
    store.delete("u1", "s1")
    assert default_title_from_user_text("") == "新会话"
    assert len(default_title_from_user_text("字" * 50)) == 30


def test_prompt_history_from_detail() -> None:
    detail = {
        "turns": [
            {"user": "q1", "assistant": {"text": "a1"}},
            {"user": "q2", "assistant": {"text": "a2"}},
        ]
    }
    pairs = prompt_history_from_detail(detail, rounds=1)
    assert pairs == [("user", "q2"), ("assistant", "a2")]
    assert prompt_history_from_detail(None, rounds=10) == []


def test_slots_policy_and_entity_helpers() -> None:
    slots: dict[str, dict[str, dict]] = {}
    assert set_slot(slots, "t", "page", "2", "user") is False
    assert set_slot(slots, "t", "title", "模型自造标题", "inferred") is False
    assert set_slot(slots, "t", "priority", "P1", "inferred") is True
    assert set_slot(slots, "t", "title", "真实标题", "user") is True
    assert set_slot(slots, "t", "reqCode", "REQ-20261230-0001", "resolved") is True
    facts = user_fact_slots(slots, "t")
    assert any("真实标题" in line for line in facts)
    assert not any("page" in line or "2" == line for line in facts)
    assert missing_required_fields("rdmp_requirement_create", slots, ["title"]) == []
    assert missing_required_fields("rdmp_requirement_create", {}, []) == ["title"]
    missing_reject = missing_required_fields("rdmp_requirement_reject", {}, [])
    assert "target" in missing_reject and "opinion" in missing_reject
    assert is_req_code("REQ-20261230-0001") and not is_req_code("42")
    assert is_numeric_id("42") and not is_numeric_id("abc")
    text = format_candidates([{"reqCode": "REQ-20261230-0001", "title": "A"}])
    assert "REQ-20261230-0001" in text and "REQ-YYYYMMDD-NNNN" in text


def test_idempotency_store_and_keyed_locks() -> None:
    clock = {"now": 1000.0}
    store = IdempotencyStore(ttl_seconds=60, clock=lambda: clock["now"])
    data = {"text": "首次结果", "degraded": False}
    store.put("k1", data)
    got = store.get("k1")
    assert got == data
    got["text"] = "changed"
    assert store.get("k1")["text"] == "首次结果"
    # 降级结果不入缓存
    store.put("k2", {"text": "降级", "degraded": True})
    assert store.get("k2") is None
    clock["now"] += 61
    assert store.get("k1") is None

    locks = KeyedLocks()
    order: list[int] = []
    with locks.hold(("u", "s")):
        order.append(1)
    with locks.hold(("u", "s")):
        order.append(2)
    assert order == [1, 2]
