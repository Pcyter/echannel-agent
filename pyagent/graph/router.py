"""需求审批工作流 HTTP 路由 + 只读查看器路由。

- POST/GET /api/v1/workflows/requirements... 返回 WorkflowView 直接形态（非 ApiResponse）
- GET /api/v1/workflows/debug/* 使用 ApiResponse 信封
"""

from __future__ import annotations

import logging
from typing import Any

from fastapi import APIRouter, HTTPException, Request
from fastapi.responses import JSONResponse
from pydantic import BaseModel

from pyagent.errors import api_fail, api_ok
from pyagent.graph import state as S
from pyagent.graph.viewer import diagram as build_diagram
from pyagent.graph.viewer import trace as load_trace
from pyagent.graph.workflow import get_workflow_service
from pyagent.tracing import current_trace_id

logger = logging.getLogger("pyagent.graph.router")

router = APIRouter()


class SubmitRequest(BaseModel):
    model_config = {"extra": "ignore"}

    workflowId: str | None = None
    title: str | None = None
    description: str | None = None
    priority: str | None = None
    mode: str | None = None
    requirementId: Any = None
    reqCode: str | None = None
    reviewer: str | None = None
    version: Any = None


class DecisionRequest(BaseModel):
    model_config = {"extra": "ignore"}

    decision: str | None = None
    opinion: str | None = None


def _is_blank(value: Any) -> bool:
    return value is None or str(value).strip() == ""


@router.post("/api/v1/workflows/requirements")
def submit_workflow(request: Request, req: SubmitRequest) -> JSONResponse:
    state = request.app.state.pyagent
    service = get_workflow_service(state)
    trace_id = request.headers.get("x-trace-id")
    user_id = request.headers.get("x-user-id")
    existing_review = (req.mode or "").strip().lower() == "existing"
    target: dict[str, Any] | None = None
    if existing_review:
        if _is_blank(req.requirementId) and _is_blank(req.reqCode):
            raise HTTPException(status_code=400, detail="既有需求评审需要提供 requirementId 或 reqCode")
        target = {
            "requirementId": None if _is_blank(req.requirementId) else str(req.requirementId).strip(),
            "reqCode": None if _is_blank(req.reqCode) else str(req.reqCode).strip(),
            "version": req.version,
        }
    else:
        if _is_blank(req.title):
            raise HTTPException(status_code=400, detail="需求标题不能为空")
        if _is_blank(req.description):
            raise HTTPException(status_code=400, detail="需求描述不能为空")
        if _is_blank(req.reviewer):
            raise HTTPException(status_code=400, detail="新建需求必须指定审批人")
    view = service.submit(
        workflow_id=req.workflowId,
        title=req.title,
        description=req.description,
        priority=req.priority,
        trace_id=trace_id,
        user_id=user_id,
        reviewer=req.reviewer,
        target=target,
    )
    logger.info(
        "workflow.submit traceId=%s workflowId=%s mode=%s status=%s",
        trace_id or "-",
        view.get("workflowId"),
        view.get("reviewMode"),
        view.get("status"),
    )
    return JSONResponse(status_code=200, content=view)


@router.get("/api/v1/workflows/requirements/{workflow_id}")
def view_workflow(request: Request, workflow_id: str) -> JSONResponse:
    state = request.app.state.pyagent
    service = get_workflow_service(state)
    return JSONResponse(status_code=200, content=service.view(workflow_id))


@router.post("/api/v1/workflows/requirements/{workflow_id}/decision")
def decide_workflow(request: Request, workflow_id: str, req: DecisionRequest) -> JSONResponse:
    state = request.app.state.pyagent
    service = get_workflow_service(state)
    trace_id = request.headers.get("x-trace-id")
    user_id = request.headers.get("x-user-id")
    decision = S.parse_decision(req.decision)
    if decision is None:
        logger.warning(
            "workflow.decision.invalid traceId=%s workflowId=%s decision=%s",
            trace_id or "-",
            workflow_id,
            "UNKNOWN",
        )
        invalid_view = {
            "workflowId": workflow_id,
            "status": "INVALID_DECISION",
            "missingFields": [],
            "analysis": "",
            "approvalOpinion": "",
            "requirementId": "",
            "failure": "审批决策需为 APPROVE、MODIFY 或 REJECT",
            "traceId": trace_id if trace_id is not None else "",
            "reviewMode": "NEW",
            "targetRequirementId": "",
            "targetReqCode": "",
        }
        return JSONResponse(status_code=400, content=invalid_view)
    view = service.decide(workflow_id, decision, req.opinion, trace_id, user_id)
    logger.info(
        "workflow.decide traceId=%s workflowId=%s decision=%s status=%s",
        trace_id or "-",
        workflow_id,
        decision,
        view.get("status"),
    )
    return JSONResponse(status_code=200, content=view)


@router.get("/api/v1/workflows/debug/diagram")
def debug_diagram(request: Request, type: str | None = None) -> Any:
    try:
        data = build_diagram(type)
        return api_ok(data)
    except Exception:
        logger.warning("生成流程结构图失败 traceId=%s", current_trace_id())
        return api_fail(1011, "流程结构图暂不可用，请稍后重试", http_status=200)


@router.get("/api/v1/workflows/debug/trace/{workflow_id}")
def debug_trace(request: Request, workflow_id: str) -> Any:
    state = request.app.state.pyagent
    try:
        steps = load_trace(state, workflow_id)
        return api_ok(steps)
    except Exception:
        logger.warning("读取流程轨迹失败 workflowId=%s traceId=%s", workflow_id, current_trace_id())
        return api_fail(1012, "流程轨迹暂不可用，请稍后重试", http_status=200)
