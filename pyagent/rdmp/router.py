"""RDMP 领域 HTTP 路由（需求 / 评论 / 历史 / 统计 / 字典）。"""

from __future__ import annotations

from datetime import date

from fastapi import APIRouter
from pydantic import BaseModel, ConfigDict

from pyagent.errors import api_ok
from pyagent.rdmp import service
from pyagent.rdmp.db import session_scope

router = APIRouter()


class _Req(BaseModel):
    model_config = ConfigDict(extra="ignore")


class CreateRequirementRequest(_Req):
    title: str | None = None
    description: str | None = None
    type: str | None = None
    priority: str | None = None
    owner: str | None = None
    reviewer: str | None = None
    expectDate: date | None = None


class UpdateRequirementRequest(_Req):
    version: int
    title: str | None = None
    description: str | None = None
    type: str | None = None
    priority: str | None = None
    owner: str | None = None
    reviewer: str | None = None
    expectDate: date | None = None


class TransitionRequest(_Req):
    action: str
    remark: str | None = None
    version: int


class CreateCommentRequest(_Req):
    content: str


class CreateDictItemRequest(_Req):
    dictType: str
    itemCode: str
    itemLabel: str
    sort: int | None = None
    color: str | None = None
    remark: str | None = None


class UpdateDictItemRequest(_Req):
    version: int
    itemLabel: str | None = None
    sort: int | None = None
    color: str | None = None
    status: int | None = None
    remark: str | None = None


# --------------------------------------------------------------------------- #
# 需求
# --------------------------------------------------------------------------- #
@router.post("/api/v1/requirements")
def create_requirement(req: CreateRequirementRequest):
    with session_scope() as session:
        data = service.create_requirement(
            session,
            title=req.title,
            description=req.description,
            type_code=req.type,
            priority=req.priority,
            owner=req.owner,
            reviewer=req.reviewer,
            expect_date=req.expectDate,
        )
    return api_ok(data)


# 注意：/stats 必须先于 /{req_id} 注册，避免被路径参数吞掉
@router.get("/api/v1/requirements/stats")
def requirement_stats():
    with session_scope() as session:
        return api_ok(service.status_counts(session))


@router.get("/api/v1/requirements")
def list_requirements(
    status: str | None = None,
    priority: str | None = None,
    type: str | None = None,
    keyword: str | None = None,
    reqCode: str | None = None,
    page: int = 1,
    size: int = 20,
):
    with session_scope() as session:
        data = service.page_requirements(
            session,
            status=status,
            priority=priority,
            type_code=type,
            keyword=keyword,
            req_code=reqCode,
            page=page,
            size=size,
        )
    return api_ok(data)


@router.get("/api/v1/requirements/{req_id}")
def requirement_detail(req_id: int):
    with session_scope() as session:
        return api_ok(service.requirement_detail(session, req_id))


@router.put("/api/v1/requirements/{req_id}")
def update_requirement(req_id: int, req: UpdateRequirementRequest):
    with session_scope() as session:
        data = service.update_requirement(
            session,
            req_id,
            version=req.version,
            title=req.title,
            description=req.description,
            type_code=req.type,
            priority=req.priority,
            owner=req.owner,
            reviewer=req.reviewer,
            expect_date=req.expectDate,
        )
    return api_ok(data)


@router.post("/api/v1/requirements/{req_id}/transitions")
def transition_requirement(req_id: int, req: TransitionRequest):
    with session_scope() as session:
        data = service.transition(
            session,
            req_id,
            action=req.action,
            remark=req.remark,
            version=req.version,
        )
    return api_ok(data)


# --------------------------------------------------------------------------- #
# 评论与历史
# --------------------------------------------------------------------------- #
@router.get("/api/v1/requirements/{req_id}/comments")
def list_comments(req_id: int):
    with session_scope() as session:
        return api_ok(service.list_comments(session, req_id))


@router.post("/api/v1/requirements/{req_id}/comments")
def create_comment(req_id: int, req: CreateCommentRequest):
    with session_scope() as session:
        data = service.create_comment(session, req_id, req.content)
    return api_ok(data)


@router.get("/api/v1/requirements/{req_id}/history")
def list_history(req_id: int):
    with session_scope() as session:
        return api_ok(service.list_history(session, req_id))


# --------------------------------------------------------------------------- #
# 字典
# --------------------------------------------------------------------------- #
@router.get("/api/v1/dicts/types")
def list_dict_types():
    with session_scope() as session:
        return api_ok(service.list_dict_types(session))


@router.get("/api/v1/dicts/{dict_type}/items")
def list_dict_items(dict_type: str):
    with session_scope() as session:
        return api_ok(service.list_dict_items(session, dict_type))


@router.post("/api/v1/dicts/items")
def create_dict_item(req: CreateDictItemRequest):
    with session_scope() as session:
        data = service.create_dict_item(
            session,
            dict_type=req.dictType,
            item_code=req.itemCode,
            item_label=req.itemLabel,
            sort=req.sort,
            color=req.color,
            remark=req.remark,
        )
    return api_ok(data)


@router.put("/api/v1/dicts/items/{item_id}")
def update_dict_item(item_id: int, req: UpdateDictItemRequest):
    with session_scope() as session:
        data = service.update_dict_item(
            session,
            item_id,
            version=req.version,
            item_label=req.itemLabel,
            sort=req.sort,
            color=req.color,
            status=req.status,
            remark=req.remark,
        )
    return api_ok(data)


@router.delete("/api/v1/dicts/items/{item_id}")
def delete_dict_item(item_id: int):
    with session_scope() as session:
        service.delete_dict_item(session, item_id)
    return api_ok(None)
