"""RDMP 需求领域服务层（对齐 Java RequirementService/CommentService/DictService/StatsService）。"""

from __future__ import annotations

import logging
import re
import time
from datetime import date, datetime
from typing import Any

from sqlalchemy import delete as sa_delete
from sqlalchemy import func, select, text, update as sa_update
from sqlalchemy.exc import IntegrityError

from pyagent.errors import (
    CODE_DICT_DUPLICATE,
    CODE_DICT_IN_USE,
    CODE_INVALID_TRANSITION,
    CODE_NOT_FOUND,
    CODE_NOT_REVIEWER,
    CODE_TERMINAL_READONLY,
    CODE_VALIDATION,
    CODE_VERSION_CONFLICT,
    BizError,
)
from pyagent.rdmp.models import ReqComment, ReqHistory, ReqRequirement, SysDictItem, SysDictType
from pyagent.rdmp.req_code import next_req_code, today_shanghai
from pyagent.rdmp.state_machine import REQ_STATUSES, get_action, is_terminal
from pyagent.tracing import current_user_id

logger = logging.getLogger("pyagent.rdmp")

MAX_ITEMS_PER_TYPE = 200
_ITEM_CODE_RE = re.compile(r"^[A-Za-z0-9_-]{1,32}$")

# dictType → (业务表/业务列 或 history field) 引用扫描映射
REFERENCE_SCANS: dict[str, tuple[tuple[str, str], ...]] = {
    "REQ_TYPE": (("t_req_requirement", "type"), ("history", "type")),
    "REQ_PRIORITY": (("t_req_requirement", "priority"), ("history", "priority")),
    "REQ_STATUS_LABEL": (("t_req_requirement", "status"), ("history", "status")),
}


def _operator() -> str:
    return current_user_id()


def _not_blank(value: str | None) -> bool:
    return value is not None and str(value).strip() != ""


def _require_len(value: str | None, max_len: int, message: str) -> None:
    if value is not None and len(str(value)) > max_len:
        raise BizError(CODE_VALIDATION, message)


def _check_version(provided: int | None, current: int | None) -> None:
    if provided is None or current is None or int(provided) != int(current):
        raise BizError(CODE_VERSION_CONFLICT, "数据已被他人修改，请刷新")


def _fmt_dt(value: Any) -> str | None:
    if value is None:
        return None
    if isinstance(value, datetime):
        return value.strftime("%Y-%m-%d %H:%M:%S.") + f"{value.microsecond // 1000:03d}"
    return str(value)


def _fmt_date(value: Any) -> str | None:
    if value is None:
        return None
    if isinstance(value, datetime):
        return value.date().isoformat()
    if isinstance(value, date):
        return value.isoformat()
    return str(value)[:10]


# --------------------------------------------------------------------------- #
# 视图装配
# --------------------------------------------------------------------------- #
def requirement_view(r: ReqRequirement) -> dict[str, Any]:
    return {
        "id": int(r.id) if r.id is not None else None,
        "reqCode": r.req_code,
        "title": r.title,
        "description": r.description,
        "type": r.type,
        "priority": r.priority,
        "status": r.status,
        "owner": r.owner,
        "reporter": r.reporter,
        "reviewer": r.reviewer,
        "expectDate": _fmt_date(r.expect_date),
        "acceptDate": _fmt_date(r.accept_date),
        "version": int(r.version) if r.version is not None else None,
        "createdBy": r.created_by,
        "updatedBy": r.updated_by,
        "createdAt": _fmt_dt(r.created_at),
        "updatedAt": _fmt_dt(r.updated_at),
    }


def comment_view(c: ReqComment) -> dict[str, Any]:
    return {
        "id": int(c.id) if c.id is not None else None,
        "requirementId": int(c.requirement_id),
        "content": c.content,
        "author": c.author,
        "createdAt": _fmt_dt(c.created_at),
    }


def history_view(h: ReqHistory) -> dict[str, Any]:
    return {
        "id": int(h.id) if h.id is not None else None,
        "action": h.action,
        "field": h.field,
        "oldValue": h.old_value,
        "newValue": h.new_value,
        "remark": h.remark,
        "operator": h.operator,
        "createdAt": _fmt_dt(h.created_at),
    }


def dict_type_view(t: SysDictType) -> dict[str, Any]:
    return {"id": int(t.id), "dictType": t.dict_type, "name": t.name, "remark": t.remark}


def dict_item_view(i: SysDictItem) -> dict[str, Any]:
    return {
        "id": int(i.id),
        "dictType": i.dict_type,
        "itemCode": i.item_code,
        "itemLabel": i.item_label,
        "sort": int(i.sort) if i.sort is not None else 0,
        "color": i.color,
        "status": int(i.status) if i.status is not None else None,
        "version": int(i.version) if i.version is not None else None,
        "remark": i.remark,
        "createdBy": i.created_by,
        "updatedBy": i.updated_by,
        "createdAt": _fmt_dt(i.created_at),
        "updatedAt": _fmt_dt(i.updated_at),
    }


# --------------------------------------------------------------------------- #
# 字典基础查询
# --------------------------------------------------------------------------- #
def _dict_map(session, dict_type: str) -> dict[str, SysDictItem]:
    rows = session.execute(select(SysDictItem).where(SysDictItem.dict_type == dict_type)).scalars().all()
    return {item.item_code: item for item in rows}


def _label_color(session, dict_type: str, code: str | None) -> dict[str, Any] | None:
    if code is None:
        return None
    item = _dict_map(session, dict_type).get(code)
    if item is None:
        return {"code": code, "label": code, "color": None}
    return {"code": code, "label": item.item_label, "color": item.color}


def _ensure_dict_code(session, dict_type: str, code: str) -> None:
    found = session.execute(
        select(SysDictItem.id)
        .where(
            SysDictItem.dict_type == dict_type,
            SysDictItem.item_code == code,
            SysDictItem.status == 1,
        )
        .limit(1)
    ).first()
    if found is None:
        raise BizError(CODE_VALIDATION, f"非法字典编码: {dict_type}.{code}")


def _ensure_type_exists(session, dict_type: str) -> None:
    found = session.execute(
        select(SysDictType.id)
        .where(SysDictType.dict_type == dict_type, SysDictType.status == 1)
        .limit(1)
    ).first()
    if found is None:
        raise BizError(CODE_NOT_FOUND, f"字典类型不存在: {dict_type}")


# --------------------------------------------------------------------------- #
# 需求 CRUD
# --------------------------------------------------------------------------- #
def get_requirement(session, req_id: int) -> ReqRequirement:
    row = session.execute(
        select(ReqRequirement).where(ReqRequirement.id == req_id, ReqRequirement.deleted == 0)
    ).scalar_one_or_none()
    if row is None:
        logger.warning("requirement.get 未命中 id=%s operator=%s", req_id, _operator())
        raise BizError(CODE_NOT_FOUND, "需求不存在")
    return row


def find_requirement_by_code(session, req_code: str) -> ReqRequirement | None:
    return session.execute(
        select(ReqRequirement).where(
            ReqRequirement.req_code == req_code, ReqRequirement.deleted == 0
        )
    ).scalar_one_or_none()


def create_requirement(
    session,
    *,
    title: str | None,
    description: str | None = None,
    type_code: str | None = None,
    priority: str | None = None,
    owner: str | None = None,
    reviewer: str | None = None,
    expect_date: date | None = None,
) -> dict[str, Any]:
    if title is None or not str(title).strip():
        raise BizError(CODE_VALIDATION, "标题不能为空")
    _require_len(title, 200, "标题长度≤200")
    _require_len(description, 65535, "描述长度≤65535")
    _require_len(type_code, 32, "类型编码长度≤32")
    _require_len(priority, 16, "优先级编码长度≤16")
    _require_len(owner, 64, "负责人长度≤64")
    _require_len(reviewer, 64, "审批人长度≤64")

    type_value = type_code if _not_blank(type_code) else "FEATURE"
    priority_value = priority if _not_blank(priority) else "P2"
    _ensure_dict_code(session, "REQ_TYPE", type_value)
    _ensure_dict_code(session, "REQ_PRIORITY", priority_value)

    op = _operator()
    req_code: str | None = None
    for attempt in range(1, 4):
        try:
            req_code = next_req_code(session)
            row = ReqRequirement(
                req_code=req_code,
                title=title,
                description=description,
                type=type_value,
                priority=priority_value,
                status="DRAFT",
                owner=owner,
                reporter=op,
                reviewer=reviewer,
                expect_date=expect_date,
                version=1,
                created_by=op,
                updated_by=op,
                deleted=0,
            )
            session.add(row)
            session.flush()
            session.add(ReqHistory(requirement_id=row.id, action="CREATE", operator=op))
            session.commit()
            session.refresh(row)
            logger.info(
                "requirement.create reqCode=%s id=%s type=%s priority=%s operator=%s attempt=%s",
                row.req_code,
                row.id,
                type_value,
                priority_value,
                op,
                attempt,
            )
            return requirement_view(row)
        except IntegrityError:
            session.rollback()
            logger.warning("requirement.create 编号冲突重试 reqCode=%s attempt=%s", req_code or "-", attempt)
    logger.error("requirement.create 编号生成冲突重试耗尽 title=%s operator=%s", title, op)
    raise RuntimeError("编号生成冲突重试耗尽")


def page_requirements(
    session,
    *,
    status: str | None = None,
    priority: str | None = None,
    type_code: str | None = None,
    keyword: str | None = None,
    req_code: str | None = None,
    page: int = 1,
    size: int = 20,
) -> dict[str, Any]:
    current_page = max(int(page or 1), 1)
    page_size = 20 if size is None or int(size) <= 0 else min(int(size), 100)
    conditions = [ReqRequirement.deleted == 0]
    if _not_blank(status):
        conditions.append(ReqRequirement.status == status)
    if _not_blank(priority):
        conditions.append(ReqRequirement.priority == priority)
    if _not_blank(type_code):
        conditions.append(ReqRequirement.type == type_code)
    if _not_blank(keyword):
        conditions.append(ReqRequirement.title.like(f"%{keyword}%"))
    if _not_blank(req_code):
        conditions.append(ReqRequirement.req_code == req_code)
    total = session.execute(select(func.count()).select_from(ReqRequirement).where(*conditions)).scalar() or 0
    rows = (
        session.execute(
            select(ReqRequirement)
            .where(*conditions)
            .order_by(ReqRequirement.id.desc())
            .offset((current_page - 1) * page_size)
            .limit(page_size)
        )
        .scalars()
        .all()
    )
    return {
        "total": int(total),
        "page": current_page,
        "size": page_size,
        "records": [requirement_view(row) for row in rows],
    }


def requirement_detail(session, req_id: int) -> dict[str, Any]:
    row = get_requirement(session, req_id)
    return {
        "requirement": requirement_view(row),
        "type": _label_color(session, "REQ_TYPE", row.type),
        "priority": _label_color(session, "REQ_PRIORITY", row.priority),
        "status": _label_color(session, "REQ_STATUS_LABEL", row.status),
    }


def update_requirement(
    session,
    req_id: int,
    *,
    version: int | None,
    title: str | None = None,
    description: str | None = None,
    type_code: str | None = None,
    priority: str | None = None,
    owner: str | None = None,
    reviewer: str | None = None,
    expect_date: date | None = None,
) -> dict[str, Any]:
    row = get_requirement(session, req_id)
    if is_terminal(row.status):
        logger.warning(
            "requirement.update 终态拒编辑 reqCode=%s status=%s operator=%s",
            row.req_code,
            row.status,
            _operator(),
        )
        raise BizError(CODE_TERMINAL_READONLY, "终态需求禁止编辑")
    if version is None or int(version) != int(row.version):
        logger.warning(
            "requirement.update 乐观锁冲突 reqCode=%s expectedVersion=%s providedVersion=%s operator=%s",
            row.req_code,
            row.version,
            version,
            _operator(),
        )
        raise BizError(CODE_VERSION_CONFLICT, "数据已被他人修改，请刷新")

    _require_len(title, 200, "标题长度≤200")
    _require_len(type_code, 32, "类型编码长度≤32")
    _require_len(priority, 16, "优先级编码长度≤16")
    _require_len(owner, 64, "负责人长度≤64")
    _require_len(reviewer, 64, "审批人长度≤64")

    if _not_blank(type_code) and type_code != row.type:
        _ensure_dict_code(session, "REQ_TYPE", type_code)
    if _not_blank(priority) and priority != row.priority:
        _ensure_dict_code(session, "REQ_PRIORITY", priority)

    op = _operator()
    pending_history: list[ReqHistory] = []
    changed: list[str] = []

    def diff(field: str, old_value: str | None, new_value: str | None) -> bool:
        if old_value == new_value:
            return False
        pending_history.append(
            ReqHistory(
                requirement_id=row.id,
                action="UPDATE",
                field=field,
                old_value=old_value,
                new_value=new_value,
                operator=op,
            )
        )
        return True

    new_title = row.title if title is None else title
    if diff("title", row.title, new_title):
        changed.append("title")
    new_desc = row.description if description is None else description
    if diff("description", row.description, new_desc):
        changed.append("description")
    new_type = type_code if _not_blank(type_code) else row.type
    if diff("type", row.type, new_type):
        changed.append("type")
    new_priority = priority if _not_blank(priority) else row.priority
    if diff("priority", row.priority, new_priority):
        changed.append("priority")
    new_owner = row.owner if owner is None else owner
    if diff("owner", row.owner, new_owner):
        changed.append("owner")
    new_reviewer = row.reviewer if reviewer is None else reviewer
    if diff("reviewer", row.reviewer, new_reviewer):
        changed.append("reviewer")
    old_expect = _fmt_date(row.expect_date)
    new_expect = row.expect_date if expect_date is None else expect_date
    new_expect_str = _fmt_date(new_expect)
    if diff("expectDate", old_expect, new_expect_str):
        changed.append("expectDate")

    if not changed:
        logger.debug("requirement.update 无字段变化 reqCode=%s id=%s operator=%s", row.req_code, req_id, op)
        return requirement_view(row)

    result = session.execute(
        sa_update(ReqRequirement)
        .where(
            ReqRequirement.id == req_id,
            ReqRequirement.version == int(version),
            ReqRequirement.deleted == 0,
        )
        .values(
            title=new_title,
            description=new_desc,
            type=new_type,
            priority=new_priority,
            owner=new_owner,
            reviewer=new_reviewer,
            expect_date=new_expect,
            updated_by=op,
            version=int(version) + 1,
        )
    )
    if result.rowcount == 0:
        session.rollback()
        logger.warning(
            "requirement.update 并发写冲突 reqCode=%s version=%s changedFields=%s operator=%s",
            row.req_code,
            version,
            changed,
            op,
        )
        raise BizError(CODE_VERSION_CONFLICT, "数据已被他人修改，请刷新")
    session.add_all(pending_history)
    session.commit()
    logger.info(
        "requirement.update reqCode=%s id=%s changedFields=%s fields=%s operator=%s",
        row.req_code,
        req_id,
        len(changed),
        changed,
        op,
    )
    session.expire_all()
    return requirement_view(get_requirement(session, req_id))


def transition(
    session,
    req_id: int,
    *,
    action: str | None,
    remark: str | None = None,
    version: int | None,
) -> dict[str, Any]:
    started = time.perf_counter()
    row = get_requirement(session, req_id)
    if is_terminal(row.status):
        logger.warning(
            "requirement.transition 终态拒流转 reqCode=%s action=%s status=%s operator=%s",
            row.req_code,
            action,
            row.status,
            _operator(),
        )
        raise BizError(CODE_INVALID_TRANSITION, "终态需求不可流转")
    if action is None or not str(action).strip():
        raise BizError(CODE_VALIDATION, "action 不能为空")
    _require_len(remark, 512, "备注长度≤512")
    act = get_action(action)
    if act is None or not act.allows_from(row.status):
        logger.warning(
            "requirement.transition 非法动作 reqCode=%s action=%s status=%s operator=%s",
            row.req_code,
            action,
            row.status,
            _operator(),
        )
        raise BizError(CODE_INVALID_TRANSITION, f"非法流转动作: {action}（当前 {row.status}）")
    op = _operator()
    if act.reviewer_only:
        reviewer = row.reviewer
        if _not_blank(reviewer):
            allowed = reviewer == op
        else:
            allowed = op != row.reporter
        if not allowed:
            logger.warning(
                "requirement.transition 非审批人拒绝 reqCode=%s action=%s reviewer=%s operator=%s",
                row.req_code,
                action,
                reviewer,
                op,
            )
            raise BizError(CODE_NOT_REVIEWER, "仅审批人可执行")
    if version is None or int(version) != int(row.version):
        logger.warning(
            "requirement.transition 乐观锁冲突 reqCode=%s expectedVersion=%s providedVersion=%s operator=%s",
            row.req_code,
            row.version,
            version,
            op,
        )
        raise BizError(CODE_VERSION_CONFLICT, "数据已被他人修改，请刷新")

    old_status = row.status
    new_status = act.to_status
    new_accept_date = today_shanghai() if act.writes_accept_date else row.accept_date
    result = session.execute(
        sa_update(ReqRequirement)
        .where(
            ReqRequirement.id == req_id,
            ReqRequirement.version == int(version),
            ReqRequirement.deleted == 0,
        )
        .values(
            status=new_status,
            accept_date=new_accept_date,
            updated_by=op,
            version=int(version) + 1,
        )
    )
    if result.rowcount == 0:
        session.rollback()
        logger.warning(
            "requirement.transition 并发写冲突 reqCode=%s action=%s version=%s operator=%s",
            row.req_code,
            action,
            version,
            op,
        )
        raise BizError(CODE_VERSION_CONFLICT, "数据已被他人修改，请刷新")
    session.add(
        ReqHistory(
            requirement_id=req_id,
            action="TRANSITION",
            field="status",
            old_value=old_status,
            new_value=new_status,
            remark=remark,
            operator=op,
        )
    )
    session.commit()
    logger.info(
        "requirement.transition reqCode=%s id=%s action=%s from=%s to=%s operator=%s costMs=%s",
        row.req_code,
        req_id,
        action,
        old_status,
        new_status,
        op,
        int((time.perf_counter() - started) * 1000),
    )
    session.expire_all()
    return requirement_view(get_requirement(session, req_id))


def status_counts(session) -> dict[str, int]:
    counts: dict[str, int] = {status: 0 for status in REQ_STATUSES}
    rows = session.execute(
        select(ReqRequirement.status, func.count(ReqRequirement.id))
        .where(ReqRequirement.deleted == 0)
        .group_by(ReqRequirement.status)
    ).all()
    for status, cnt in rows:
        if status in counts:
            counts[status] = int(cnt)
    return counts


# --------------------------------------------------------------------------- #
# 评论与历史
# --------------------------------------------------------------------------- #
def create_comment(session, requirement_id: int, content: str | None) -> dict[str, Any]:
    if content is None or not str(content).strip():
        raise BizError(CODE_VALIDATION, "内容不能为空")
    _require_len(content, 2000, "内容长度≤2000")
    exists = session.execute(
        select(ReqRequirement.id)
        .where(ReqRequirement.id == requirement_id, ReqRequirement.deleted == 0)
        .limit(1)
    ).first()
    if exists is None:
        logger.warning("comment.create 需求不存在 requirementId=%s operator=%s", requirement_id, _operator())
        raise BizError(CODE_NOT_FOUND, "需求不存在")
    op = _operator()
    comment = ReqComment(requirement_id=requirement_id, content=content, author=op, deleted=0)
    session.add(comment)
    session.flush()
    session.add(ReqHistory(requirement_id=requirement_id, action="COMMENT", operator=op))
    session.commit()
    session.refresh(comment)
    logger.info(
        "comment.create requirementId=%s commentId=%s operator=%s contentLength=%s",
        requirement_id,
        comment.id,
        op,
        len(content),
    )
    return comment_view(comment)


def list_comments(session, requirement_id: int) -> list[dict[str, Any]]:
    rows = (
        session.execute(
            select(ReqComment)
            .where(ReqComment.requirement_id == requirement_id, ReqComment.deleted == 0)
            .order_by(ReqComment.created_at.asc(), ReqComment.id.asc())
        )
        .scalars()
        .all()
    )
    return [comment_view(row) for row in rows]


def list_history(session, requirement_id: int) -> list[dict[str, Any]]:
    rows = (
        session.execute(
            select(ReqHistory)
            .where(ReqHistory.requirement_id == requirement_id)
            .order_by(ReqHistory.created_at.desc(), ReqHistory.id.desc())
        )
        .scalars()
        .all()
    )
    return [history_view(row) for row in rows]


# --------------------------------------------------------------------------- #
# 字典管理
# --------------------------------------------------------------------------- #
def list_dict_types(session) -> list[dict[str, Any]]:
    rows = (
        session.execute(
            select(SysDictType).where(SysDictType.status == 1).order_by(SysDictType.id.asc())
        )
        .scalars()
        .all()
    )
    return [dict_type_view(row) for row in rows]


def list_dict_items(session, dict_type: str) -> list[dict[str, Any]]:
    _ensure_type_exists(session, dict_type)
    rows = (
        session.execute(
            select(SysDictItem)
            .where(SysDictItem.dict_type == dict_type, SysDictItem.status == 1)
            .order_by(SysDictItem.sort.asc(), SysDictItem.id.asc())
        )
        .scalars()
        .all()
    )
    return [dict_item_view(row) for row in rows]


def create_dict_item(
    session,
    *,
    dict_type: str | None,
    item_code: str | None,
    item_label: str | None,
    sort: int | None = None,
    color: str | None = None,
    remark: str | None = None,
) -> dict[str, Any]:
    if not _not_blank(dict_type):
        raise BizError(CODE_VALIDATION, "dictType 不能为空")
    assert dict_type is not None
    _require_len(dict_type, 64, "dictType 长度≤64")
    if not _not_blank(item_code):
        raise BizError(CODE_VALIDATION, "itemCode 不能为空")
    assert item_code is not None
    if not _ITEM_CODE_RE.fullmatch(item_code):
        raise BizError(CODE_VALIDATION, "字典编码须为字母/数字/中划线/下划线，长度≤32")
    if not _not_blank(item_label):
        raise BizError(CODE_VALIDATION, "itemLabel 不能为空")
    assert item_label is not None
    _require_len(item_label, 128, "itemLabel 长度≤128")
    _require_len(color, 32, "color 长度≤32")
    _require_len(remark, 512, "remark 长度≤512")

    _ensure_type_exists(session, dict_type)
    duplicate = session.execute(
        select(SysDictItem.id)
        .where(SysDictItem.dict_type == dict_type, SysDictItem.item_code == item_code)
        .limit(1)
    ).first()
    if duplicate is not None:
        logger.warning(
            "dict.create 编码重复 dictType=%s itemCode=%s operator=%s", dict_type, item_code, _operator()
        )
        raise BizError(CODE_DICT_DUPLICATE, "字典编码重复")
    count = session.execute(
        select(func.count()).select_from(SysDictItem).where(SysDictItem.dict_type == dict_type)
    ).scalar() or 0
    if int(count) >= MAX_ITEMS_PER_TYPE:
        logger.warning(
            "dict.create 类型项数达上限 dictType=%s limit=%s operator=%s",
            dict_type,
            MAX_ITEMS_PER_TYPE,
            _operator(),
        )
        raise BizError(CODE_VALIDATION, f"该类型字典项已达上限 {MAX_ITEMS_PER_TYPE}")

    op = _operator()
    item = SysDictItem(
        dict_type=dict_type,
        item_code=item_code,
        item_label=item_label,
        sort=0 if sort is None else int(sort),
        color=color,
        remark=remark,
        status=1,
        version=1,
        created_by=op,
        updated_by=op,
    )
    session.add(item)
    session.commit()
    session.refresh(item)
    logger.info("dict.create dictType=%s itemCode=%s id=%s operator=%s", dict_type, item_code, item.id, op)
    return dict_item_view(item)


def _get_dict_item(session, item_id: int) -> SysDictItem:
    item = session.execute(select(SysDictItem).where(SysDictItem.id == item_id)).scalar_one_or_none()
    if item is None:
        logger.warning("dict.get 未命中 id=%s operator=%s", item_id, _operator())
        raise BizError(CODE_NOT_FOUND, "字典项不存在")
    return item


def update_dict_item(
    session,
    item_id: int,
    *,
    version: int | None,
    item_label: str | None = None,
    sort: int | None = None,
    color: str | None = None,
    status: int | None = None,
    remark: str | None = None,
) -> dict[str, Any]:
    item = _get_dict_item(session, item_id)
    _check_version(version, item.version)
    _require_len(item_label, 128, "itemLabel 长度≤128")
    _require_len(color, 32, "color 长度≤32")
    _require_len(remark, 512, "remark 长度≤512")
    new_label = item.item_label if item_label is None else item_label
    new_sort = item.sort if sort is None else int(sort)
    new_color = item.color if color is None else color
    new_status = item.status if status is None else int(status)
    new_remark = item.remark if remark is None else remark
    op = _operator()
    result = session.execute(
        sa_update(SysDictItem)
        .where(SysDictItem.id == item_id, SysDictItem.version == int(version or 0))
        .values(
            item_label=new_label,
            sort=new_sort,
            color=new_color,
            status=new_status,
            remark=new_remark,
            updated_by=op,
            version=int(version or 0) + 1,
        )
    )
    if result.rowcount == 0:
        session.rollback()
        logger.warning(
            "dict.update 乐观锁冲突 id=%s dictType=%s itemCode=%s version=%s operator=%s",
            item_id,
            item.dict_type,
            item.item_code,
            version,
            op,
        )
        raise BizError(CODE_VERSION_CONFLICT, "数据已被他人修改，请刷新")
    session.commit()
    logger.info(
        "dict.update id=%s dictType=%s itemCode=%s status=%s operator=%s",
        item_id,
        item.dict_type,
        item.item_code,
        new_status,
        op,
    )
    session.expire_all()
    return dict_item_view(_get_dict_item(session, item_id))


def _is_referenced(session, dict_type: str, code: str) -> bool:
    scans = REFERENCE_SCANS.get(dict_type)
    if not scans:
        return False
    for table, column in scans:
        if table == "history":
            count = session.execute(
                text(
                    "SELECT COUNT(*) FROM t_req_history "
                    "WHERE field = :field AND (old_value = :code OR new_value = :code)"
                ),
                {"field": column, "code": code},
            ).scalar()
        else:
            count = session.execute(
                text(f"SELECT COUNT(*) FROM {table} WHERE {column} = :code"),
                {"code": code},
            ).scalar()
        if count is not None and int(count) > 0:
            return True
    return False


def delete_dict_item(session, item_id: int) -> None:
    item = _get_dict_item(session, item_id)
    if _is_referenced(session, item.dict_type, item.item_code):
        logger.warning(
            "dict.delete 被引用拒绝 id=%s dictType=%s itemCode=%s operator=%s",
            item_id,
            item.dict_type,
            item.item_code,
            _operator(),
        )
        raise BizError(CODE_DICT_IN_USE, "该项已被引用，不可删除（可停用）")
    session.execute(sa_delete(SysDictItem).where(SysDictItem.id == item_id))
    session.commit()
    logger.info(
        "dict.delete id=%s dictType=%s itemCode=%s operator=%s",
        item_id,
        item.dict_type,
        item.item_code,
        _operator(),
    )
