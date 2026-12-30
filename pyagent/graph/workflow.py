"""需求审批工作流（LangGraph 1.x StateGraph + SQLite checkpointer + interrupt_before）。

NEW 链：submit → analyze → approval_opinion → [interrupt_before persist] → persist
EXISTING 链：submit(mode=existing) → review_precheck → approval_opinion → [interrupt_before review_persist] → review_persist
状态键名/取值对齐 Java RequirementWorkflowState。
"""

from __future__ import annotations

import logging
import re
import threading
import uuid
from typing import Any, TypedDict

import httpx

from pyagent.config import Settings
from pyagent.graph import state as S
from pyagent.graph.delegate import (
    A2aDelegationException,
    AnalysisCommand,
    RequirementAnalysis,
    RequirementAnalysisDelegator,
    analysis_to_markdown,
)

logger = logging.getLogger("pyagent.graph")

LOW_CONFIDENCE_MARKERS = (
    "置信度低",
    "置信度：低",
    "置信度:低",
    "查询结果为 0 条",
    "查询结果为0条",
    "未查到需求",
    "未找到需求",
    "查不到",
    "未命中",
    "无法校验",
    "暂不能形成",
    "信息不足",
    "数据不足",
    "信息补齐前",
    "暂无可展示的中文摘要",
    "无有效数据",
)

READ_ONLY_TOOL = "query"
DELEGATE_TOOL = "agent_analyze"
PERSIST_TOOL = "persist"
TRANSITION_TOOL = "transition"


class WorkflowToolError(Exception):
    pass


class WorkflowState(TypedDict, total=False):
    workflowId: str
    title: str
    description: str
    priority: str
    missingFields: list[str]
    analysis: str
    analysisSummary: str
    delegatedTaskId: str
    userId: str
    reviewer: str
    approvalOpinion: str
    decision: str
    decidedOpinion: str
    requirementId: str
    targetRequirementId: str
    targetReqCode: str
    reviewMode: str
    targetStatus: str
    targetVersion: str
    expectedVersion: str
    traceId: str
    status: str
    failure: str


def _text(state: dict[str, Any], key: str) -> str:
    value = state.get(key)
    return "" if value is None else str(value)


def _reason_of(message: str | None) -> str:
    text = (message or "").strip()
    if not text:
        return "请稍后重试"
    if text.startswith("需求已创建") and len(text) <= 120:
        return text
    if len(text) > 40:
        return "请稍后重试"
    if not re.fullmatch(r"[\u4e00-\u9fa5，。、：；！？（）()0-9A-Za-z\-— ]+", text):
        return "请稍后重试"
    if not any("\u4e00" <= ch <= "\u9fa5" for ch in text):
        return "请稍后重试"
    return text


def _failed(message: str) -> dict[str, Any]:
    return {S.STATUS: S.STATUS_FAILED, S.FAILURE: message}


class WorkflowTools:
    """工作流节点经 HTTP 调 RDMP 数据面（受控工具面）。"""

    def __init__(self, settings: Settings, *, trace_id: str = "", user_id: str = "") -> None:
        self.settings = settings
        self.trace_id = trace_id
        self.user_id = user_id
        self.base = settings.rdmp_base_url.rstrip("/")

    def _headers(self) -> dict[str, str]:
        headers = {"X-Trace-Id": self.trace_id or "-"}
        if self.user_id:
            headers["X-User-Id"] = self.user_id
        return headers

    def _request(self, method: str, path: str, *, params: dict[str, Any] | None = None, json: Any = None) -> dict[str, Any]:
        try:
            resp = httpx.request(
                method,
                self.base + path,
                headers=self._headers(),
                params=params,
                json=json,
                timeout=15.0,
            )
        except httpx.HTTPError as exc:
            raise WorkflowToolError("需求平台暂时不可用，请稍后重试") from exc
        try:
            body = resp.json()
        except Exception:
            body = {"code": resp.status_code, "message": "需求平台返回异常"}
        if not isinstance(body, dict):
            body = {"code": resp.status_code, "message": "需求平台返回异常"}
        return body

    def find_similar(self, title: str) -> list[str]:
        if not title or not title.strip():
            return []
        body = self._request("GET", "/api/v1/requirements", params={"keyword": title.strip(), "size": 5})
        if body.get("code") != 0:
            raise WorkflowToolError(body.get("message") or "需求查询未成功")
        records = (body.get("data") or {}).get("records") or []
        return [str(item.get("reqCode") or item.get("title") or "") for item in records if isinstance(item, dict)]

    def precheck_existing(self, requirement_id: str, req_code: str) -> dict[str, Any] | None:
        if requirement_id and requirement_id.strip():
            body = self._request("GET", f"/api/v1/requirements/{requirement_id.strip()}")
            if body.get("code") == 0 and isinstance(body.get("data"), dict):
                req = body["data"].get("requirement") or {}
                if req:
                    return {
                        "requirementId": str(req.get("id") or requirement_id.strip()),
                        "reqCode": str(req.get("reqCode") or ""),
                        "status": str(req.get("status") or ""),
                        "version": int(req.get("version") or 0),
                    }
            if body.get("code") == 1001:
                return None
            raise WorkflowToolError(body.get("message") or "需求状态核对未成功")
        if req_code and req_code.strip():
            body = self._request(
                "GET", "/api/v1/requirements", params={"reqCode": req_code.strip(), "size": 1}
            )
            if body.get("code") != 0:
                raise WorkflowToolError(body.get("message") or "需求状态核对未成功")
            records = (body.get("data") or {}).get("records") or []
            if not records:
                return None
            req = records[0]
            return {
                "requirementId": str(req.get("id") or ""),
                "reqCode": str(req.get("reqCode") or req_code.strip()),
                "status": str(req.get("status") or ""),
                "version": int(req.get("version") or 0),
            }
        return None

    def persist_requirement(
        self,
        *,
        workflow_id: str,
        title: str,
        description: str,
        priority: str,
        analysis: str,
        opinion: str,
        reviewer: str,
    ) -> dict[str, Any]:
        payload: dict[str, Any] = {"title": title, "description": description, "reviewer": reviewer}
        if priority and priority.strip():
            payload["priority"] = priority.strip()
        body = self._request("POST", "/api/v1/requirements", json=payload)
        if body.get("code") != 0 or not isinstance(body.get("data"), dict):
            raise WorkflowToolError(body.get("message") or "需求创建未成功")
        data = body["data"]
        req_id = data.get("id")
        req_code = data.get("reqCode") or ""
        if req_id is None:
            raise WorkflowToolError("需求创建未返回需求标识")
        if opinion and opinion.strip():
            comment_body = self._request(
                "POST", f"/api/v1/requirements/{req_id}/comments", json={"content": opinion}
            )
            if comment_body.get("code") != 0:
                raise WorkflowToolError(f"需求已创建 {req_code}，但审批意见未能保存：{comment_body.get('message') or '请稍后重试'}")
        if self.settings.normalized_submit_after_persist == "submit-review":
            transition_body = self._request(
                "POST",
                f"/api/v1/requirements/{req_id}/transitions",
                json={"action": "submit_review", "remark": "流程审批通过，转入需求评审", "version": 1},
            )
            if transition_body.get("code") != 0:
                message = transition_body.get("message") or "请稍后重试"
                raise WorkflowToolError(f"需求已创建 {req_code}，但未能进入评审：{message}")
        return {"requirementId": str(req_id), "reqCode": str(req_code)}

    def transition_existing(
        self,
        *,
        requirement_id: str,
        req_code: str,
        action: str,
        remark: str,
        version: int,
    ) -> dict[str, Any]:
        target_id: int | None = None
        if requirement_id and requirement_id.strip().isdigit():
            target_id = int(requirement_id.strip())
        elif req_code and req_code.strip():
            found = self.precheck_existing("", req_code.strip())
            if found is None:
                raise WorkflowToolError("没有找到这条需求，请核对需求编号后重新提交")
            target_id = int(found["requirementId"])
        if target_id is None:
            raise WorkflowToolError("没有找到这条需求，请核对需求编号后重新提交")
        body = self._request(
            "POST",
            f"/api/v1/requirements/{target_id}/transitions",
            json={"action": action, "remark": remark, "version": int(version or 0)},
        )
        if body.get("code") != 0 or not isinstance(body.get("data"), dict):
            raise WorkflowToolError(body.get("message") or "需求流转未成功")
        data = body["data"]
        return {
            "requirementId": str(data.get("id") or target_id),
            "status": str(data.get("status") or ""),
            "version": int(data.get("version") or 0),
        }


class RequirementApprovalGraph:
    def __init__(self, settings: Settings, checkpointer: Any) -> None:
        from langgraph.graph import END, START, StateGraph

        self.settings = settings
        self.delegator = RequirementAnalysisDelegator(settings)

        def make_tools(state: dict[str, Any]) -> WorkflowTools:
            return WorkflowTools(
                settings,
                trace_id=_text(state, S.TRACE_ID),
                user_id=_text(state, S.USER_ID),
            )

        def node_submit(state: dict[str, Any]) -> dict[str, Any]:
            existing = _text(state, S.REVIEW_MODE) == S.MODE_EXISTING
            missing: list[str] = []
            if existing:
                if not _text(state, S.TARGET_REQUIREMENT_ID).strip() and not _text(state, S.TARGET_REQ_CODE).strip():
                    missing.append("需求编号")
            else:
                if not _text(state, S.TITLE).strip():
                    missing.append("需求标题")
                if not _text(state, S.DESCRIPTION).strip():
                    missing.append("需求描述")
            if missing:
                return {S.MISSING_FIELDS: missing, S.STATUS: S.STATUS_NEEDS_INPUT}
            return {S.STATUS: S.STATUS_SUBMITTED}

        def delegated_text(analysis: RequirementAnalysis) -> str:
            return analysis_to_markdown(analysis)

        def node_analyze(state: dict[str, Any]) -> dict[str, Any]:
            tools = make_tools(state)
            title = _text(state, S.TITLE)
            workflow_id = _text(state, S.WORKFLOW_ID)
            trace_id = _text(state, S.TRACE_ID)
            if settings.delegate_enabled:
                try:
                    analysis = self.delegator.analyze(
                        AnalysisCommand(
                            workflow_id=workflow_id,
                            title=title,
                            description=_text(state, S.DESCRIPTION),
                            priority=_text(state, S.PRIORITY),
                            trace_id=trace_id,
                            user_id=_text(state, S.USER_ID),
                        )
                    )
                    if analysis is not None:
                        supplement = ""
                        try:
                            similar = tools.find_similar(title)
                            if similar:
                                supplement = "\n\n### 历史需求参考\n参考历史需求：" + "、".join(similar) + "。"
                            else:
                                supplement = "\n\n### 历史需求参考\n未匹配到可参考的历史需求。"
                        except WorkflowToolError:
                            supplement = "\n\n### 历史需求参考\n历史需求查询暂不可用。"
                        return {
                            S.DELEGATED_TASK_ID: analysis.task_id,
                            S.ANALYSIS_SUMMARY: analysis.summary,
                            S.ANALYSIS: delegated_text(analysis) + supplement,
                            S.STATUS: S.STATUS_ANALYZED,
                        }
                except A2aDelegationException as exc:
                    logger.warning("需求分析委托失败 workflowId=%s taskId=%s reason=%s", workflow_id, exc.task_id, exc.message)
                    update = _failed(exc.message)
                    update[S.DELEGATED_TASK_ID] = exc.task_id
                    return update
                except Exception:
                    logger.exception("需求分析委托异常 workflowId=%s", workflow_id)
                    return _failed("需求分析暂不可用，请稍后重试")
            try:
                similar = tools.find_similar(title)
                if similar:
                    analysis_text = f"已参考 {len(similar)} 条历史需求：" + "、".join(similar)
                else:
                    analysis_text = "未找到可参考的历史需求，按新需求立项。"
                return {S.ANALYSIS: analysis_text, S.STATUS: S.STATUS_ANALYZED}
            except Exception:
                logger.exception("需求分析阶段查询历史需求失败 workflowId=%s", workflow_id)
                return _failed("需求分析所需的查询暂不可用，请稍后重试")

        def node_review_precheck(state: dict[str, Any]) -> dict[str, Any]:
            tools = make_tools(state)
            workflow_id = _text(state, S.WORKFLOW_ID)
            trace_id = _text(state, S.TRACE_ID)
            try:
                existing = tools.precheck_existing(
                    _text(state, S.TARGET_REQUIREMENT_ID), _text(state, S.TARGET_REQ_CODE)
                )
                if existing is None:
                    return _failed("没有找到这条需求，请核对需求编号后重新提交")
                if existing["status"] != "REVIEWING":
                    return _failed(f"该需求当前状态是「{existing['status']}」，不在评审中，无法执行评审流转")
                expected_raw = _text(state, S.EXPECTED_VERSION)
                expected = int(expected_raw) if expected_raw.isdigit() else 0
                if expected > 0 and expected != int(existing["version"]):
                    return _failed(
                        f"该需求已被他人修改（当前版本 {existing['version']}），请复核最新内容后重新提交评审"
                    )
                update: dict[str, Any] = {
                    S.TARGET_REQUIREMENT_ID: existing["requirementId"],
                    S.TARGET_REQ_CODE: existing["reqCode"],
                    S.TARGET_STATUS: existing["status"],
                    S.TARGET_VERSION: str(existing["version"]),
                }
                base = (
                    f"既有需求评审：目标 {existing['reqCode']}，当前状态 {existing['status']}，"
                    f"版本 {existing['version']}。"
                )
                if settings.delegate_enabled:
                    try:
                        analysis = self.delegator.analyze(
                            AnalysisCommand(
                                workflow_id=workflow_id,
                                title=f"既有需求评审 {existing['reqCode']}",
                                description=base + "请给出评审关注点、风险点与处理建议。",
                                priority="",
                                trace_id=trace_id,
                                user_id=_text(state, S.USER_ID),
                                req_code=existing["reqCode"],
                            )
                        )
                        if analysis is not None:
                            update[S.DELEGATED_TASK_ID] = analysis.task_id
                            update[S.ANALYSIS_SUMMARY] = analysis.summary
                            update[S.ANALYSIS] = (
                                delegated_text(analysis)
                                + "\n\n### 评审对象\n"
                                + f"- 需求编号：{existing['reqCode']}\n"
                                + f"- 当前状态：{existing['status']}\n"
                                + f"- 版本：{existing['version']}\n"
                            )
                            update[S.STATUS] = S.STATUS_ANALYZED
                            return update
                    except A2aDelegationException as exc:
                        logger.warning("既有需求评审委托失败 workflowId=%s taskId=%s reason=%s", workflow_id, exc.task_id, exc.message)
                        failure = _failed(exc.message)
                        failure[S.DELEGATED_TASK_ID] = exc.task_id
                        return failure
                    except Exception:
                        logger.exception("既有需求评审委托异常 workflowId=%s", workflow_id)
                        return _failed("需求分析暂不可用，请稍后重试")
                update[S.ANALYSIS] = base
                update[S.STATUS] = S.STATUS_ANALYZED
                return update
            except WorkflowToolError as exc:
                return _failed(str(exc) or "需求状态核对未成功")
            except Exception:
                logger.exception("既有需求预检失败 workflowId=%s", workflow_id)
                return _failed("需求状态核对暂不可用，请稍后重试")

        def node_approval_opinion(state: dict[str, Any]) -> dict[str, Any]:
            basis = _text(state, S.ANALYSIS_SUMMARY).strip() or _text(state, S.ANALYSIS).strip()
            insufficient = (not basis) or any(marker in basis for marker in LOW_CONFIDENCE_MARKERS)
            prefix = "信息不足，暂不形成审批结论（不建议直接批准）；" if insufficient else "同意立项。"
            return {S.APPROVAL_OPINION: prefix + basis, S.STATUS: S.STATUS_AWAITING_APPROVAL}

        def node_persist(state: dict[str, Any]) -> dict[str, Any]:
            decision = S.parse_decision(state.get(S.DECISION))
            if decision is None:
                return _failed("未收到有效的审批结论，流程已暂停，请重新提交审批决策")
            if decision == "REJECT":
                return {S.APPROVAL_OPINION: _text(state, S.DECIDED_OPINION), S.STATUS: S.STATUS_REJECTED}
            opinion = _text(state, S.DECIDED_OPINION) if decision == "MODIFY" else _text(state, S.APPROVAL_OPINION)
            if not opinion.strip():
                return _failed("修改后的审批意见为空，流程已暂停，请重新提交审批决策")
            tools = make_tools(state)
            try:
                persisted = tools.persist_requirement(
                    workflow_id=_text(state, S.WORKFLOW_ID),
                    title=_text(state, S.TITLE),
                    description=_text(state, S.DESCRIPTION),
                    priority=_text(state, S.PRIORITY),
                    analysis=_text(state, S.ANALYSIS),
                    opinion=opinion,
                    reviewer=_text(state, S.REVIEWER),
                )
                return {
                    S.APPROVAL_OPINION: opinion,
                    S.REQUIREMENT_ID: persisted["requirementId"],
                    S.STATUS: S.STATUS_PERSISTED,
                }
            except Exception as exc:
                logger.warning("需求落库失败 workflowId=%s", _text(state, S.WORKFLOW_ID))
                return _failed("需求落库未成功：" + _reason_of(str(exc)))

        def node_review_persist(state: dict[str, Any]) -> dict[str, Any]:
            decision = S.parse_decision(state.get(S.DECISION))
            if decision is None:
                return _failed("未收到有效的评审结论，流程已暂停，请重新提交评审决策")
            if decision in ("MODIFY", "REJECT"):
                opinion = _text(state, S.DECIDED_OPINION)
            else:
                opinion = _text(state, S.APPROVAL_OPINION)
            if not opinion.strip():
                hint = (
                    "驳回意见为空，流程已暂停；请填写驳回原因后重新提交评审决策"
                    if decision == "REJECT"
                    else "评审意见为空，流程已暂停，请重新提交评审决策"
                )
                return _failed(hint)
            action = "reject" if decision == "REJECT" else "approve"
            tools = make_tools(state)
            version_raw = _text(state, S.TARGET_VERSION)
            version = int(version_raw) if version_raw.isdigit() else 0
            try:
                result = tools.transition_existing(
                    requirement_id=_text(state, S.TARGET_REQUIREMENT_ID),
                    req_code=_text(state, S.TARGET_REQ_CODE),
                    action=action,
                    remark=opinion,
                    version=version,
                )
                return {
                    S.APPROVAL_OPINION: opinion,
                    S.REQUIREMENT_ID: result["requirementId"],
                    S.TARGET_STATUS: result["status"],
                    S.TARGET_VERSION: str(result["version"]),
                    S.STATUS: S.STATUS_REJECTED if decision == "REJECT" else S.STATUS_PERSISTED,
                }
            except Exception as exc:
                logger.warning("既有需求流转失败 workflowId=%s", _text(state, S.WORKFLOW_ID))
                return _failed("需求流转未成功：" + _reason_of(str(exc)))

        def route_submit(state: dict[str, Any]) -> str:
            status = _text(state, S.STATUS)
            if status == S.STATUS_FAILED:
                return "failed"
            if status == S.STATUS_NEEDS_INPUT:
                return "needs_input"
            return "existing" if _text(state, S.REVIEW_MODE) == S.MODE_EXISTING else "new"

        def route_continue(state: dict[str, Any]) -> str:
            return "failed" if _text(state, S.STATUS) == S.STATUS_FAILED else "continue"

        def route_after_opinion(state: dict[str, Any]) -> str:
            if _text(state, S.STATUS) == S.STATUS_FAILED:
                return "failed"
            return "existing" if _text(state, S.REVIEW_MODE) == S.MODE_EXISTING else "new"

        graph = StateGraph(WorkflowState)
        graph.add_node(S.NODE_SUBMIT, node_submit)
        graph.add_node(S.NODE_ANALYZE, node_analyze)
        graph.add_node(S.NODE_REVIEW_PRECHECK, node_review_precheck)
        graph.add_node(S.NODE_APPROVAL_OPINION, node_approval_opinion)
        graph.add_node(S.NODE_PERSIST, node_persist)
        graph.add_node(S.NODE_REVIEW_PERSIST, node_review_persist)

        graph.add_edge(START, S.NODE_SUBMIT)
        graph.add_conditional_edges(
            S.NODE_SUBMIT,
            route_submit,
            {
                "new": S.NODE_ANALYZE,
                "existing": S.NODE_REVIEW_PRECHECK,
                "needs_input": END,
                "failed": END,
            },
        )
        graph.add_conditional_edges(
            S.NODE_ANALYZE,
            route_continue,
            {"continue": S.NODE_APPROVAL_OPINION, "failed": END},
        )
        graph.add_conditional_edges(
            S.NODE_REVIEW_PRECHECK,
            route_continue,
            {"continue": S.NODE_APPROVAL_OPINION, "failed": END},
        )
        graph.add_conditional_edges(
            S.NODE_APPROVAL_OPINION,
            route_after_opinion,
            {"new": S.NODE_PERSIST, "existing": S.NODE_REVIEW_PERSIST, "failed": END},
        )
        graph.add_edge(S.NODE_PERSIST, END)
        graph.add_edge(S.NODE_REVIEW_PERSIST, END)

        self.compiled = graph.compile(
            checkpointer=checkpointer,
            interrupt_before=[S.NODE_PERSIST, S.NODE_REVIEW_PERSIST],
        )


def build_checkpointer(settings: Settings) -> Any:
    ctype = (settings.graph_checkpoint_type or "sqlite").strip().lower()
    if ctype in ("memory", "inmemory", "mem"):
        from langgraph.checkpoint.memory import MemorySaver

        return MemorySaver()
    if ctype in ("postgres", "postgresql"):
        try:
            from langgraph.checkpoint.postgres import PostgresSaver  # type: ignore

            if not settings.rdmp_base_url:
                raise RuntimeError("postgres checkpointer 未配置")
            return PostgresSaver.from_conn_string(settings.db_url)
        except Exception as exc:  # pragma: no cover - 可选依赖
            raise RuntimeError("Postgres checkpointer 不可用，请改用 sqlite 或安装对应依赖") from exc
    from pathlib import Path
    import sqlite3

    directory = Path(settings.graph_checkpoint_dir or "./data/graph-checkpoints")
    directory.mkdir(parents=True, exist_ok=True)
    db_path = directory / "checkpoints.sqlite"
    conn = sqlite3.connect(str(db_path), check_same_thread=False)
    from langgraph.checkpoint.sqlite import SqliteSaver

    saver = SqliteSaver(conn)
    try:
        saver.setup()
    except Exception:
        pass
    return saver


def _view_from_state(
    workflow_id: str,
    values: dict[str, Any] | None,
    *,
    fallback_status: str = "",
    override_failure: str | None = None,
) -> dict[str, Any]:
    data = values or {}
    status = _text(data, S.STATUS) or fallback_status or ""
    missing = data.get(S.MISSING_FIELDS)
    missing_list = [str(item) for item in missing] if isinstance(missing, list) else []
    return {
        "workflowId": workflow_id,
        "status": status,
        "missingFields": missing_list,
        "analysis": _text(data, S.ANALYSIS),
        "approvalOpinion": _text(data, S.APPROVAL_OPINION),
        "requirementId": _text(data, S.REQUIREMENT_ID),
        "failure": override_failure if override_failure is not None else _text(data, S.FAILURE),
        "traceId": _text(data, S.TRACE_ID),
        "reviewMode": _text(data, S.REVIEW_MODE) or S.MODE_NEW,
        "targetRequirementId": _text(data, S.TARGET_REQUIREMENT_ID),
        "targetReqCode": _text(data, S.TARGET_REQ_CODE),
    }


def _pending_next(next_nodes: Any) -> bool:
    try:
        values = tuple(next_nodes or ())
    except TypeError:
        return False
    return any(node not in (None, "", "__end__", "__start__", "END", "START") for node in values)


class WorkflowService:
    """审批工作流对外编排（提交/查看/决策）。"""

    def __init__(self, settings: Settings, *, checkpointer: Any | None = None) -> None:
        self.settings = settings
        self.checkpointer = checkpointer if checkpointer is not None else build_checkpointer(settings)
        self.graph = RequirementApprovalGraph(settings, self.checkpointer).compiled
        self._lock = threading.RLock()

    @staticmethod
    def _config(workflow_id: str) -> dict[str, Any]:
        return {"configurable": {"thread_id": workflow_id}}

    def submit(
        self,
        *,
        workflow_id: str | None,
        title: str | None,
        description: str | None,
        priority: str | None,
        trace_id: str | None,
        user_id: str | None,
        reviewer: str | None,
        target: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        wf_id = (workflow_id or "").strip() or f"wf-{uuid.uuid4()}"
        trace = trace_id or ""
        if target is None and not (reviewer or "").strip():
            logger.info("workflow.submit.reject.no-reviewer traceId=%s workflowId=%s", trace, wf_id)
            return _view_from_state(
                wf_id,
                {
                    S.STATUS: S.STATUS_NEEDS_INPUT,
                    S.MISSING_FIELDS: ["需求审批人"],
                    S.FAILURE: "新建需求必须指定审批人，请补充审批人后重新提交；本次未创建流程检查点",
                    S.TRACE_ID: trace,
                },
                fallback_status=S.STATUS_NEEDS_INPUT,
            )
        input_state: dict[str, Any] = {
            S.WORKFLOW_ID: wf_id,
            S.TRACE_ID: trace,
            S.USER_ID: user_id or "",
        }
        if target is not None:
            input_state[S.REVIEW_MODE] = S.MODE_EXISTING
            input_state[S.TARGET_REQUIREMENT_ID] = str(target.get("requirementId") or "")
            input_state[S.TARGET_REQ_CODE] = str(target.get("reqCode") or "")
            version = target.get("version")
            try:
                version_number = int(version) if version is not None else 0
            except (TypeError, ValueError):
                version_number = 0
            if version_number > 0:
                input_state[S.EXPECTED_VERSION] = str(version_number)
        else:
            input_state[S.TITLE] = title or ""
            input_state[S.DESCRIPTION] = description or ""
            input_state[S.PRIORITY] = priority or ""
            input_state[S.REVIEWER] = reviewer or ""
        config = self._config(wf_id)
        try:
            with self._lock:
                self.graph.invoke(input_state, config)
                snapshot = self.graph.get_state(config)
            values = dict(getattr(snapshot, "values", None) or {})
            next_nodes = tuple(getattr(snapshot, "next", ()) or ())
            fallback = S.STATUS_AWAITING_APPROVAL if _pending_next(next_nodes) else ""
            return _view_from_state(wf_id, values, fallback_status=fallback)
        except Exception:
            logger.exception("workflow.submit 失败 workflowId=%s", wf_id)
            return _view_from_state(
                wf_id,
                {S.STATUS: S.STATUS_FAILED, S.FAILURE: "流程提交未成功，请稍后重试", S.TRACE_ID: trace},
                fallback_status=S.STATUS_FAILED,
            )

    def snapshot(self, workflow_id: str) -> tuple[dict[str, Any], bool]:
        config = self._config(workflow_id)
        with self._lock:
            snapshot = self.graph.get_state(config)
        values = dict(getattr(snapshot, "values", None) or {})
        next_nodes = tuple(getattr(snapshot, "next", ()) or ())
        return values, _pending_next(next_nodes)

    def view(self, workflow_id: str) -> dict[str, Any]:
        try:
            values, _ = self.snapshot(workflow_id)
            return _view_from_state(workflow_id, values or None)
        except Exception:
            logger.warning("读取流程快照失败，按空状态处理 workflowId=%s", workflow_id)
            return _view_from_state(workflow_id, None)

    def has_pending_step(self, workflow_id: str) -> bool:
        try:
            _, pending = self.snapshot(workflow_id)
            return pending
        except Exception:
            return False

    def decide(
        self,
        workflow_id: str,
        decision: str,
        opinion: str | None,
        trace_id: str | None,
        user_id: str | None,
    ) -> dict[str, Any]:
        config = self._config(workflow_id)
        try:
            with self._lock:
                snapshot = self.graph.get_state(config)
                values = dict(getattr(snapshot, "values", None) or {})
                pending = _pending_next(getattr(snapshot, "next", ()) or ())
                if not pending:
                    logger.info("流程无待执行中断，按既有结果返回 workflowId=%s", workflow_id)
                    return _view_from_state(workflow_id, values or None)
                existing_review = _text(values, S.REVIEW_MODE) == S.MODE_EXISTING
                identity_error: str | None = None
                if not user_id or not user_id.strip():
                    identity_error = (
                        "决策请求缺少审批人身份，请携带调用方身份后重试；流程仍停在中断点，未产生写入"
                    )
                elif not existing_review:
                    reviewer = _text(values, S.REVIEWER)
                    if not reviewer.strip():
                        identity_error = (
                            "本流程未登记审批人，无法校验决策身份；请重新提交并指定审批人；流程仍停在中断点，未产生写入"
                        )
                    elif reviewer != user_id.strip():
                        identity_error = (
                            f"本流程的审批人是「{reviewer}」，当前身份不是该流程的审批人，不能代为决策；"
                            "流程仍停在中断点，未产生写入"
                        )
                if identity_error is not None:
                    logger.info("workflow.decide 身份校验拒绝 workflowId=%s", workflow_id)
                    return _view_from_state(
                        workflow_id,
                        values,
                        fallback_status=S.STATUS_AWAITING_APPROVAL,
                        override_failure=identity_error,
                    )
                if decision == "REJECT" and not (opinion or "").strip():
                    hint = (
                        "驳回既有需求必须填写驳回原因，请补充评审意见后再次提交；流程仍停在评审中断点。"
                        if existing_review
                        else "驳回需求必须填写驳回原因，请补充意见后再次提交；流程仍停在审批中断点。"
                    )
                    logger.info("驳回意见为空，拒绝推进 workflowId=%s", workflow_id)
                    return _view_from_state(
                        workflow_id,
                        values,
                        fallback_status=S.STATUS_AWAITING_APPROVAL,
                        override_failure=hint,
                    )
                update: dict[str, Any] = {S.DECISION: decision, S.DECIDED_OPINION: opinion or ""}
                if trace_id:
                    update[S.TRACE_ID] = trace_id
                try:
                    self.graph.update_state(config, update)
                    self.graph.invoke(None, config)
                    snapshot2 = self.graph.get_state(config)
                    return _view_from_state(workflow_id, dict(getattr(snapshot2, "values", None) or {}))
                except Exception:
                    logger.exception("流程恢复失败 workflowId=%s traceId=%s", workflow_id, trace_id)
                    return _view_from_state(
                        workflow_id,
                        values,
                        fallback_status=S.STATUS_AWAITING_APPROVAL,
                        override_failure="流程恢复未成功，请稍后重试",
                    )
        except Exception:
            logger.exception("workflow.decide 读取快照失败 workflowId=%s", workflow_id)
            return _view_from_state(workflow_id, None)


def get_workflow_service(state: Any) -> WorkflowService:
    """按 AppState 懒加载并缓存 WorkflowService。"""
    existing = getattr(state, "graph_runtime", None)
    if existing is not None:
        return existing
    service = WorkflowService(state.settings)
    state.graph_runtime = service
    return service
