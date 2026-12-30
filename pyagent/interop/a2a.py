"""A2A 1.0 JSON-RPC 服务端：AgentCard（按前缀区分 runtime/graph，裸路径合并）与 SendMessage/GetTask。"""

from __future__ import annotations

import asyncio
import logging
import threading
import uuid
from typing import Any

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from pyagent.graph import state as S
from pyagent.graph.workflow import get_workflow_service
from pyagent.interop.a2a_store import A2aTaskStore, make_task, task_state, task_text
from pyagent.runtime.agent import AgentRuntime
from pyagent.runtime.tools import parse_allowed_tools_header
from pyagent.session.history import prompt_history_from_detail
from pyagent.tracing import current_trace_id, get_header

logger = logging.getLogger("pyagent.a2a")

router = APIRouter()

PROTOCOL_VERSION = "1.0"
JSONRPC_VERSION = "2.0"
ERR_PARSE = -32700
ERR_INVALID_REQUEST = -32600
ERR_METHOD_NOT_FOUND = -32601
ERR_INVALID_PARAMS = -32602
ERR_INTERNAL = -32603
ERR_UNSUPPORTED_VERSION = -32001
ERR_UNAUTHORIZED = -32002

WRITE_TOOLS_AGUI = ["rdmp_requirement_create", "rdmp_requirement_approve"]


def _rpc_ok(request_id: Any, result: Any) -> dict[str, Any]:
    return {"jsonrpc": JSONRPC_VERSION, "id": request_id, "result": result, "error": None}


def _rpc_fail(request_id: Any, code: int, message: str, trace: str) -> dict[str, Any]:
    return {
        "jsonrpc": JSONRPC_VERSION,
        "id": request_id,
        "result": None,
        "error": {"code": code, "message": message, "traceId": trace, "data": None},
    }


def _base_url(request: Request, prefix: str | None) -> str:
    scheme = request.url.scheme or "http"
    host = request.headers.get("host") or "localhost:9080"
    base = f"{scheme}://{host}"
    return f"{base}/api/{prefix}" if prefix else base


def _runtime_card(base_url: str) -> dict[str, Any]:
    rpc_url = base_url.rstrip("/") + "/a2a"
    return {
        "name": "echannel-agent-runtime",
        "description": "独立多轮问答运行时，承接多轮思考、多工具调用与长会话记忆",
        "url": rpc_url,
        "version": "1.0.0",
        "protocolVersion": PROTOCOL_VERSION,
        "preferredTransport": "JSONRPC",
        "supportedInterfaces": [{"protocolBinding": "JSONRPC", "protocolVersion": PROTOCOL_VERSION, "url": rpc_url}],
        "capabilities": {"streaming": True, "stateTransitionHistory": True},
        "skills": [
            {
                "id": "dialogue_qa",
                "name": "多轮记忆问答",
                "description": "基于会话槽位与历史的多轮思考问答；写操作需显式授权",
                "tags": ["dialogue", "reasoning", "tools"],
            },
            {
                "id": "requirement_analysis",
                "name": "需求分析委托",
                "description": "只读需求分析：多轮推理产出结构化分析结论，写操作需显式授权",
                "tags": ["workflow", "analysis", "read-only"],
            },
        ],
        "defaultInputModes": ["text/plain"],
        "defaultOutputModes": ["text/plain"],
    }


def _graph_card(base_url: str) -> dict[str, Any]:
    rpc_url = base_url.rstrip("/") + "/a2a"
    return {
        "name": "echannel-agent-graph",
        "description": "需求审批工作流：提交 → 分析 → 审批意见 → 人工中断 → 落库",
        "url": rpc_url,
        "version": "1.0.0",
        "protocolVersion": PROTOCOL_VERSION,
        "preferredTransport": "JSONRPC",
        "supportedInterfaces": [{"protocolBinding": "JSONRPC", "protocolVersion": PROTOCOL_VERSION, "url": rpc_url}],
        "capabilities": {"streaming": False, "stateTransitionHistory": True},
        "skills": [
            {
                "id": "requirement_approval_workflow",
                "name": "需求审批工作流",
                "description": "确定性四阶段审批流程，审批意见生成后暂停等待人工批准/修改/驳回",
                "tags": ["workflow", "approval", "hitl"],
            }
        ],
        "defaultInputModes": ["text/plain", "application/json"],
        "defaultOutputModes": ["application/json"],
    }


def _merged_card(base_url: str) -> dict[str, Any]:
    runtime = _runtime_card(base_url)
    graph = _graph_card(base_url)
    return {
        "name": "echannel-agent",
        "description": "需求审批工作流与多轮问答运行时（合并 AgentCard）",
        "url": runtime["url"],
        "version": "1.0.0",
        "protocolVersion": PROTOCOL_VERSION,
        "preferredTransport": "JSONRPC",
        "supportedInterfaces": runtime["supportedInterfaces"],
        "capabilities": {"streaming": True, "stateTransitionHistory": True},
        "skills": runtime["skills"] + graph["skills"],
        "defaultInputModes": ["text/plain", "application/json"],
        "defaultOutputModes": ["text/plain", "application/json"],
    }


@router.get("/.well-known/agent-card.json")
def agent_card(request: Request) -> JSONResponse:
    prefix = request.scope.get("pyagent_prefix")
    if prefix == "runtime":
        card = _runtime_card(_base_url(request, "runtime"))
    elif prefix == "graph":
        card = _graph_card(_base_url(request, "graph"))
    else:
        card = _merged_card(_base_url(request, None))
    return JSONResponse(status_code=200, content=card)


# --------------------------------------------------------------------------- #
# 任务执行辅助
# --------------------------------------------------------------------------- #
def _parse_analysis_markdown(output: str) -> tuple[str, list[str], list[str]]:
    sections: dict[str, list[str]] = {"摘要": [], "风险点": [], "建议": []}
    current: str | None = None
    for raw_line in (output or "").splitlines():
        line = raw_line.strip()
        if line.startswith("## "):
            current = line[3:].strip()
            sections.setdefault(current, [])
            continue
        if not line:
            continue
        if current:
            sections.setdefault(current, []).append(line)
    summary = " ".join(sections.get("摘要") or []).strip()
    if not summary:
        for raw_line in (output or "").splitlines():
            stripped = raw_line.strip()
            if stripped and not stripped.startswith("#"):
                summary = stripped
                break

    def bullets(lines: list[str]) -> list[str]:
        result: list[str] = []
        for line in lines:
            value = line.strip()
            if value.startswith(("-", "*")):
                value = value[1:].strip()
            elif len(value) > 1 and value.split(".", 1)[0].strip().isdigit():
                value = value.split(".", 1)[-1].strip()
            if value:
                result.append(value)
        return result

    return summary, bullets(sections.get("风险点") or []), bullets(sections.get("建议") or [])


def _delegation_input(params: dict[str, Any], fallback_text: str) -> str:
    req_code = str(params.get("requirementCode") or "").strip()
    title = str(params.get("requirementTitle") or "").strip()
    description = str(params.get("requirementDescription") or "").strip()
    priority = str(params.get("requirementPriority") or "").strip()
    if not title and not description:
        requirement = "需求内容：\n" + (fallback_text or "")
    else:
        requirement = (
            f"需求编号：{req_code or '未提供'}\n"
            f"需求标题：{title}\n"
            f"需求描述：{description}\n"
            f"优先级：{priority or '未指定'}"
        )
    data_rule = (
        ""
        if not req_code
        else "提供了需求编号时，必须先按该编号精确查询需求平台数据并以查到的真实记录为依据；"
        "未查到时明确说明「未查到需求」和置信度低，不得臆测实际状态、版本或方案。\n"
    )
    return (
        "请仅做只读需求分析（不要修改任何数据）。"
        + data_rule
        + "严格按下面三个 Markdown 二级标题输出中文内容，每个标题独占一行，风险点与建议用列表：\n"
        + "## 摘要\n一句话结论，注明数据依据与置信度（高/中/低）\n"
        + "## 风险点\n最多 3 条\n"
        + "## 建议\n最多 3 条\n\n"
        + requirement
    )


def _load_history_for_task(state: Any, user_id: str, session_id: str, rounds: int) -> list[tuple[str, str]]:
    try:
        session = state.session_store.get(user_id, session_id)
    except Exception:
        session = None
    pairs: list[tuple[str, str]] = []
    if session is not None:
        for turn in session.turns[-rounds:]:
            if not isinstance(turn, dict):
                continue
            if turn.get("user"):
                pairs.append(("user", str(turn["user"])))
            assistant = turn.get("assistant") or {}
            if isinstance(assistant, dict) and assistant.get("text"):
                pairs.append(("assistant", str(assistant["text"])))
    if not pairs:
        try:
            detail = state.history_store.get_detail(user_id, session_id)
        except Exception:
            detail = None
        pairs = prompt_history_from_detail(detail, rounds)
    return pairs


def _execute_task(
    state: Any,
    task_id: str,
    session_id: str,
    input_text: str,
    user_id: str,
    trace_id: str,
    allowed_tools: list[str],
    delegation: bool,
) -> dict[str, Any]:
    settings = state.settings
    runtime = AgentRuntime(settings, state)
    history_pairs = _load_history_for_task(state, user_id, session_id, max(1, int(settings.dialogue_history_rounds or 10)))
    outcome = runtime.run_turn(
        user_id=user_id,
        session_id=session_id,
        input_text=input_text,
        allowed_tools=allowed_tools,
        max_iterations=None,
        history_pairs=history_pairs,
        slots=None,
        clarification_state=None,
        trace_id=trace_id,
        on_step=None,
    )
    denied = bool(outcome.degraded) and bool(outcome.degrade_reason) and (
        "授权" in outcome.degrade_reason or "ToolNotAllowed" in outcome.degrade_reason
    )
    if outcome.status == "NEEDS_CLARIFICATION":
        task_state_value = "input-required"
    elif outcome.status == "DEGRADED":
        task_state_value = "auth-required" if denied else "failed"
    else:
        task_state_value = "completed"
    output = outcome.text or ""
    if outcome.degraded and (not output.strip() or task_state_value != "completed"):
        output = "问答服务暂不可用，请稍后重试"
    metadata: dict[str, Any] = {"userId": user_id or "", "traceId": trace_id or "", "taskId": task_id}
    if delegation:
        if outcome.degraded:
            summary, risks, suggestions = (outcome.text or "问答服务暂不可用，请稍后重试"), [], []
        else:
            summary, risks, suggestions = _parse_analysis_markdown(output)
        analysis_status = {
            "input-required": "NEEDS_CLARIFICATION",
            "auth-required": "AUTHORIZATION_REQUIRED",
            "failed": "DEGRADED",
        }.get(task_state_value, "COMPLETED")
        metadata["analysis"] = {
            "status": analysis_status,
            "summary": summary,
            "risks": risks,
            "suggestions": suggestions,
            "taskId": task_id,
        }
    context_id = session_id if session_id else task_id
    return make_task(task_id, context_id, task_state_value, output, metadata)


def _failed_task(task_id: str, session_id: str, user_id: str, trace_id: str, message: str) -> dict[str, Any]:
    metadata: dict[str, Any] = {
        "userId": user_id or "",
        "traceId": trace_id or "",
        "taskId": task_id,
        "analysis": {
            "status": "DEGRADED",
            "summary": message,
            "risks": [],
            "suggestions": [],
            "taskId": task_id,
        },
    }
    return make_task(task_id, session_id or task_id, "failed", message, metadata)


def _run_delegation_task(
    state: Any,
    task_id: str,
    session_id: str,
    input_text: str,
    user_id: str,
    trace_id: str,
) -> None:
    store: A2aTaskStore = state.a2a_task_store
    try:
        task = _execute_task(state, task_id, session_id, input_text, user_id, trace_id, [], True)
        store.save(task)
    except Exception:
        logger.exception("A2A 委托任务执行异常 taskId=%s", task_id)
        try:
            store.save(_failed_task(task_id, session_id, user_id, trace_id, "问答服务暂不可用，请稍后重试"))
        except Exception:
            logger.warning("A2A 委托任务失败状态保存失败 taskId=%s", task_id)


# --------------------------------------------------------------------------- #
# runtime 处理
# --------------------------------------------------------------------------- #
def _runtime_send_message(
    state: Any,
    request_id: Any,
    params: dict[str, Any],
    user_id: str,
    trace_id: str,
    task_header: str | None,
    allowed_header: str | None,
) -> dict[str, Any]:
    message = params.get("message")
    if not isinstance(message, dict):
        return _rpc_fail(request_id, ERR_INVALID_PARAMS, "缺少 message 参数", trace_id)
    parts = message.get("parts")
    text = ""
    if isinstance(parts, list):
        text = "".join(str(part.get("text") or "") for part in parts if isinstance(part, dict))
    if not text.strip():
        return _rpc_fail(request_id, ERR_INVALID_PARAMS, "message.parts 中没有可处理的文本内容", trace_id)
    delegation = str(params.get("analysisMode") or "").strip() == "requirement_analysis"
    input_text = _delegation_input(params, text) if delegation else text
    session_id = str(params.get("sessionId") or message.get("contextId") or "").strip()
    task_id_param = str(params.get("taskId") or "").strip()
    resolved_task_id = task_id_param or (task_header or "").strip() or f"a2a-{uuid.uuid4()}"
    allowed = parse_allowed_tools_header(allowed_header)
    store: A2aTaskStore = state.a2a_task_store
    if delegation:
        working = make_task(
            resolved_task_id,
            session_id or resolved_task_id,
            "working",
            "需求分析进行中",
            {"userId": user_id, "traceId": trace_id, "taskId": resolved_task_id},
        )
        existing = store.begin_task(resolved_task_id, working)
        if existing is not None:
            logger.info("A2A 委托任务复用 taskId=%s state=%s", resolved_task_id, task_state(existing))
            return _rpc_ok(request_id, existing)
        thread = threading.Thread(
            target=_run_delegation_task,
            args=(state, resolved_task_id, session_id, input_text, user_id, trace_id),
            daemon=True,
        )
        thread.start()
        logger.info("A2A 委托任务已登记并返回进行中 taskId=%s", resolved_task_id)
        return _rpc_ok(request_id, working)
    existing = store.find_completed(resolved_task_id)
    if existing is not None:
        return _rpc_ok(request_id, existing)
    task = _execute_task(state, resolved_task_id, session_id, input_text, user_id, trace_id, allowed, False)
    store.save(task)
    return _rpc_ok(request_id, task)


def _runtime_get_task(state: Any, request_id: Any, task_id: str, trace_id: str) -> dict[str, Any]:
    if not task_id:
        return _rpc_fail(request_id, ERR_INVALID_PARAMS, "缺少任务标识 id", trace_id)
    store: A2aTaskStore = state.a2a_task_store
    task = store.find(task_id)
    if task is None:
        return _rpc_fail(request_id, ERR_INVALID_PARAMS, f"任务不存在：{task_id}", trace_id)
    return _rpc_ok(request_id, task)


# --------------------------------------------------------------------------- #
# graph 处理
# --------------------------------------------------------------------------- #
def _graph_view_to_task(view: dict[str, Any], trace_id: str | None = None) -> dict[str, Any]:
    status = str(view.get("status") or "")
    if status in (S.STATUS_PERSISTED, S.STATUS_REJECTED):
        state_value = "completed"
    elif status == S.STATUS_FAILED:
        state_value = "failed"
    else:
        state_value = "input-required"
    if status == S.STATUS_AWAITING_APPROVAL:
        summary = "审批意见已生成，等待人工确认：" + str(view.get("approvalOpinion") or "")
    elif status == S.STATUS_PERSISTED:
        summary = "需求已落库：" + str(view.get("requirementId") or "")
    elif status == S.STATUS_REJECTED:
        summary = "审批已驳回，未写入需求"
    elif status == S.STATUS_NEEDS_INPUT:
        summary = "需求信息不完整，请补充：" + "、".join(view.get("missingFields") or [])
    elif status == S.STATUS_FAILED:
        summary = str(view.get("failure") or "") or "流程暂不可用，请稍后重试"
    else:
        summary = "流程处理中"
    metadata = {
        "workflowId": view.get("workflowId"),
        "status": status,
        "reviewMode": view.get("reviewMode"),
        "targetRequirementId": view.get("targetRequirementId"),
        "targetReqCode": view.get("targetReqCode"),
        "requirementId": view.get("requirementId"),
        "approvalOpinion": view.get("approvalOpinion"),
        "failure": view.get("failure"),
        "traceId": trace_id or view.get("traceId") or "",
    }
    return make_task(str(view.get("workflowId") or ""), str(view.get("workflowId") or ""), state_value, summary, metadata)


def _decision_allowed(decision: str, allowed_tools: list[str]) -> bool:
    if decision == "REJECT":
        return True
    return "rdmp_requirement_persist" in allowed_tools


def _graph_send_message(
    state: Any,
    request_id: Any,
    params: dict[str, Any],
    user_id: str,
    trace_id: str,
    allowed_header: str | None,
) -> dict[str, Any]:
    service = get_workflow_service(state)
    action = str(params.get("action") or "").strip()
    workflow_id = str(params.get("workflowId") or params.get("taskId") or "").strip() or f"wf-{uuid.uuid4()}"
    if action.lower() == "decide":
        decision = S.parse_decision(params.get("decision"))
        if decision is None:
            return _rpc_fail(request_id, ERR_INVALID_PARAMS, "审批决策需为 APPROVE、MODIFY 或 REJECT", trace_id)
        allowed = parse_allowed_tools_header(allowed_header)
        if not _decision_allowed(decision, allowed):
            return _rpc_fail(request_id, ERR_UNAUTHORIZED, "未执行：该审批决策需要显式授权", trace_id)
        view = service.decide(workflow_id, decision, str(params.get("opinion") or ""), trace_id, user_id)
        return _rpc_ok(request_id, _graph_view_to_task(view, trace_id))
    title = str(params.get("title") or "").strip()
    description = str(params.get("description") or "").strip()
    mode = str(params.get("mode") or "").strip().lower()
    if mode == "existing":
        requirement_id = str(params.get("requirementId") or "").strip()
        req_code = str(params.get("reqCode") or "").strip()
        if not requirement_id and not req_code:
            return _rpc_fail(
                request_id, ERR_INVALID_PARAMS, "既有需求评审需要提供 requirementId 或 reqCode", trace_id
            )
        version = params.get("version")
        try:
            version_number = int(version) if version is not None and str(version).strip().isdigit() else None
        except (TypeError, ValueError):
            version_number = None
        view = service.submit(
            workflow_id=workflow_id,
            title=title,
            description=description,
            priority=str(params.get("priority") or ""),
            trace_id=trace_id,
            user_id=user_id,
            reviewer=None,
            target={
                "requirementId": requirement_id or None,
                "reqCode": req_code or None,
                "version": version_number,
            },
        )
        return _rpc_ok(request_id, _graph_view_to_task(view, trace_id))
    if not title:
        message = params.get("message")
        if isinstance(message, dict) and isinstance(message.get("parts"), list):
            title = "".join(
                str(part.get("text") or "") for part in message["parts"] if isinstance(part, dict)
            ).strip()
            if not description:
                description = title
    view = service.submit(
        workflow_id=workflow_id,
        title=title,
        description=description,
        priority=str(params.get("priority") or ""),
        trace_id=trace_id,
        user_id=user_id,
        reviewer=str(params.get("reviewer") or ""),
        target=None,
    )
    return _rpc_ok(request_id, _graph_view_to_task(view, trace_id))


def _graph_get_task(state: Any, request_id: Any, task_id: str, trace_id: str) -> dict[str, Any]:
    if not task_id:
        return _rpc_fail(request_id, ERR_INVALID_PARAMS, "缺少任务标识 id", trace_id)
    service = get_workflow_service(state)
    view = service.view(task_id)
    if not str(view.get("status") or "").strip():
        return _rpc_fail(request_id, ERR_INVALID_PARAMS, f"任务不存在：{task_id}", trace_id)
    return _rpc_ok(request_id, _graph_view_to_task(view, trace_id))


@router.post("/a2a")
async def a2a_jsonrpc(request: Request) -> JSONResponse:
    state = request.app.state.pyagent
    trace = current_trace_id()
    if not trace or trace == "-":
        trace = str(uuid.uuid4())
    headers = request.scope.get("headers") or []
    user_header = get_header(headers, "x-user-id")
    task_header = get_header(headers, "x-task-id")
    allowed_header = get_header(headers, "x-allowed-tools")
    prefix = request.scope.get("pyagent_prefix")
    try:
        body = await request.json()
    except Exception:
        return JSONResponse(status_code=200, content=_rpc_fail(None, ERR_PARSE, "请求格式不符合 JSON-RPC 2.0", trace))
    request_id = body.get("id") if isinstance(body, dict) else None
    if not isinstance(body, dict) or body.get("jsonrpc") != JSONRPC_VERSION or not body.get("method"):
        return JSONResponse(
            status_code=200, content=_rpc_fail(request_id, ERR_INVALID_REQUEST, "请求格式不符合 JSON-RPC 2.0", trace)
        )
    method = str(body.get("method"))
    params = body.get("params") if isinstance(body.get("params"), dict) else {}
    version = params.get("protocolVersion")
    if version is not None and str(version) != PROTOCOL_VERSION:
        return JSONResponse(
            status_code=200,
            content=_rpc_fail(request_id, ERR_UNSUPPORTED_VERSION, "仅支持 A2A 协议版本 1.0", trace),
        )
    if not user_header or not user_header.strip():
        return JSONResponse(
            status_code=200, content=_rpc_fail(request_id, ERR_UNAUTHORIZED, "缺少调用方身份标识 X-User-Id", trace)
        )
    user_id = user_header.strip()
    internal_error_message = {
        "runtime": "问答服务暂不可用，请稍后重试",
        "graph": "工作流服务暂不可用，请稍后重试",
    }.get(prefix or "", "服务暂不可用，请稍后重试")
    try:
        if method == "SendMessage":
            if prefix == "runtime":
                response = await asyncio.to_thread(
                    _runtime_send_message, state, request_id, params, user_id, trace, task_header, allowed_header
                )
            elif prefix == "graph":
                response = await asyncio.to_thread(
                    _graph_send_message, state, request_id, params, user_id, trace, allowed_header
                )
            else:
                is_analysis = str(params.get("analysisMode") or "").strip() == "requirement_analysis"
                has_workflow_hints = any(
                    key in params and params.get(key) not in (None, "")
                    for key in ("workflowId", "action", "mode", "requirementId", "reqCode", "reviewer")
                )
                if is_analysis or not has_workflow_hints:
                    response = await asyncio.to_thread(
                        _runtime_send_message, state, request_id, params, user_id, trace, task_header, allowed_header
                    )
                else:
                    response = await asyncio.to_thread(
                        _graph_send_message, state, request_id, params, user_id, trace, allowed_header
                    )
        elif method == "GetTask":
            task_id = str(params.get("id") or "").strip()
            if prefix == "runtime":
                response = _runtime_get_task(state, request_id, task_id, trace)
            elif prefix == "graph":
                response = _graph_get_task(state, request_id, task_id, trace)
            else:
                response = None
                if task_id:
                    try:
                        service = get_workflow_service(state)
                        view = service.view(task_id)
                        if str(view.get("status") or "").strip():
                            response = _rpc_ok(request_id, _graph_view_to_task(view, trace))
                    except Exception:
                        response = None
                if response is None:
                    response = _runtime_get_task(state, request_id, task_id, trace)
        else:
            response = _rpc_fail(request_id, ERR_METHOD_NOT_FOUND, f"不支持的 A2A 方法：{method}", trace)
    except Exception:
        logger.exception("A2A 请求处理失败 method=%s traceId=%s", method, trace)
        response = _rpc_fail(request_id, ERR_INTERNAL, internal_error_message, trace)
    return JSONResponse(status_code=200, content=response)
