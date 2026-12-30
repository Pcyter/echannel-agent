"""委托只读分析的 A2A 客户端与委托器（对齐 Java A2aRequirementAnalysisDelegator）。"""

from __future__ import annotations

import hashlib
import json
import logging
import time
import uuid
from dataclasses import dataclass
from typing import Any

import httpx

from pyagent.config import Settings

logger = logging.getLogger("pyagent.graph.delegate")

PROTOCOL_VERSION = "1.0"
SKILL_REQUIREMENT_ANALYSIS = "requirement_analysis"
TASK_STATE_WORKING = "working"
TASK_STATE_COMPLETED = "completed"
TASK_STATE_INPUT_REQUIRED = "input-required"
TASK_STATE_FAILED = "failed"
TASK_STATE_AUTH_REQUIRED = "auth-required"

ANALYSIS_COMPLETED = "COMPLETED"
ANALYSIS_NEEDS_CLARIFICATION = "NEEDS_CLARIFICATION"
ANALYSIS_DEGRADED = "DEGRADED"
ANALYSIS_AUTHORIZATION_REQUIRED = "AUTHORIZATION_REQUIRED"

POLL_TIMEOUT_MS = 120_000
POLL_MIN_SLEEP = 0.01
POLL_MAX_SLEEP = 0.2


class A2aTransportError(Exception):
    def __init__(self, kind: str, status_code: int = 0, message: str = "") -> None:
        super().__init__(message or kind)
        self.kind = kind  # TIMEOUT | UNREACHABLE | UNAVAILABLE
        self.status_code = status_code


class A2aDelegationException(Exception):
    def __init__(self, message: str, task_id: str) -> None:
        super().__init__(message)
        self.message = message
        self.task_id = task_id


@dataclass
class AnalysisCommand:
    workflow_id: str
    title: str
    description: str
    priority: str
    trace_id: str
    user_id: str
    req_code: str = ""


@dataclass
class RequirementAnalysis:
    status: str
    summary: str
    risks: list[str]
    suggestions: list[str]
    task_id: str


def delegated_task_id(workflow_id: str | None) -> str:
    """由 workflowId 确定派生任务 id：`a2a-analyze-<workflowId>`，超 100 字符取 SHA-256 前 32 hex。"""
    value = workflow_id or ""
    if len(value) <= 100:
        return "a2a-analyze-" + value
    digest = hashlib.sha256(value.encode("utf-8")).hexdigest()
    return "a2a-analyze-" + digest[:32]


class A2aClient:
    """A2A 1.0 JSON-RPC 客户端（不引 SDK）。"""

    def __init__(self, base_url: str, *, timeout: float = 15.0, client: httpx.Client | None = None) -> None:
        self.base = base_url.rstrip("/")
        self._own_client = client is None
        self._client = client or httpx.Client(timeout=timeout)

    def close(self) -> None:
        if self._own_client:
            try:
                self._client.close()
            except Exception:
                pass

    def _headers(self, *, user_id: str | None, trace_id: str | None, task_id: str | None) -> dict[str, str]:
        headers = {
            "Content-Type": "application/json",
            "X-Trace-Id": trace_id if trace_id else "-",
            "X-Allowed-Tools": "",
        }
        if user_id:
            headers["X-User-Id"] = user_id
        if task_id:
            headers["X-Task-Id"] = task_id
        return headers

    def discover(self) -> dict[str, Any]:
        try:
            resp = self._client.get(
                self.base + "/.well-known/agent-card.json",
                headers=self._headers(user_id=None, trace_id=None, task_id=None),
            )
        except httpx.TimeoutException as exc:
            raise A2aTransportError("TIMEOUT") from exc
        except httpx.HTTPError as exc:
            raise A2aTransportError("UNREACHABLE", 0) from exc
        if resp.status_code != 200:
            raise A2aTransportError("UNREACHABLE", resp.status_code)
        try:
            data = resp.json()
        except Exception as exc:
            raise A2aTransportError("UNAVAILABLE") from exc
        if not isinstance(data, dict):
            raise A2aTransportError("UNAVAILABLE")
        return data

    def _rpc(
        self,
        method: str,
        params: dict[str, Any],
        *,
        user_id: str | None,
        trace_id: str | None,
        task_id: str | None,
    ) -> dict[str, Any]:
        body = {"jsonrpc": "2.0", "id": str(uuid.uuid4()), "method": method, "params": params}
        try:
            resp = self._client.post(
                self.base + "/a2a",
                json=body,
                headers=self._headers(user_id=user_id, trace_id=trace_id, task_id=task_id),
            )
        except httpx.TimeoutException as exc:
            raise A2aTransportError("TIMEOUT") from exc
        except httpx.HTTPError as exc:
            raise A2aTransportError("UNREACHABLE", 0) from exc
        if resp.status_code != 200:
            raise A2aTransportError("UNREACHABLE", resp.status_code)
        try:
            data = resp.json()
        except Exception as exc:
            raise A2aTransportError("UNAVAILABLE") from exc
        if not isinstance(data, dict):
            raise A2aTransportError("UNAVAILABLE")
        return data

    def get_task(
        self,
        task_id: str,
        *,
        user_id: str | None,
        trace_id: str | None,
        context_task_id: str | None,
    ) -> dict[str, Any]:
        payload = {"protocolVersion": PROTOCOL_VERSION, "id": task_id}
        return self._rpc("GetTask", payload, user_id=user_id, trace_id=trace_id, task_id=context_task_id)

    def send_message(
        self,
        text: str,
        extra_params: dict[str, Any],
        *,
        user_id: str | None,
        trace_id: str | None,
        context_task_id: str | None,
    ) -> dict[str, Any]:
        params = {"protocolVersion": PROTOCOL_VERSION}
        params.update(extra_params or {})
        params["message"] = {
            "role": "user",
            "messageId": str(uuid.uuid4()),
            "parts": [{"kind": "text", "text": text or ""}],
        }
        return self._rpc("SendMessage", params, user_id=user_id, trace_id=trace_id, task_id=context_task_id)


class RequirementAnalysisDelegator:
    def __init__(self, settings: Settings, *, client: A2aClient | None = None) -> None:
        self.settings = settings
        self._client = client

    def _client_or_default(self) -> A2aClient:
        if self._client is None:
            self._client = A2aClient(self.settings.delegate_base_url)
        return self._client

    def analyze(self, command: AnalysisCommand) -> RequirementAnalysis | None:
        if not self.settings.delegate_enabled:
            return None
        client = self._client_or_default()
        task_id = delegated_task_id(command.workflow_id)
        session_id = "wf-" + (command.workflow_id or "")
        user_id = command.user_id if (command.user_id and command.user_id.strip()) else "graph-workflow"
        trace_id = command.trace_id

        try:
            card = client.discover()
        except Exception as exc:
            logger.warning("A2A 委托分析：AgentCard 不可达 workflowId=%s reason=%s", command.workflow_id, exc)
            raise A2aDelegationException("需求分析能力暂不可用，请稍后重试", task_id)
        skills = card.get("skills") if isinstance(card, dict) else None
        if not isinstance(skills, list) or not any(
            isinstance(skill, dict) and skill.get("id") == SKILL_REQUIREMENT_ANALYSIS for skill in skills
        ):
            raise A2aDelegationException("对端暂不支持需求分析能力，请稍后重试", task_id)
        interfaces = card.get("supportedInterfaces") if isinstance(card, dict) else None
        if not isinstance(interfaces, list) or not any(
            isinstance(item, dict)
            and item.get("protocolBinding") == "JSONRPC"
            and item.get("protocolVersion") == PROTOCOL_VERSION
            for item in interfaces
        ):
            raise A2aDelegationException("对端暂不支持所需的 A2A 传输绑定，请稍后重试", task_id)

        extra_params: dict[str, Any] = {
            "taskId": task_id,
            "sessionId": session_id,
            "analysisMode": SKILL_REQUIREMENT_ANALYSIS,
            "requirementTitle": command.title or "",
            "requirementDescription": command.description or "",
            "requirementPriority": command.priority or "",
        }
        if command.req_code:
            extra_params["requirementCode"] = command.req_code

        result = self._existing_task(client, task_id, user_id, trace_id)
        if result is None:
            try:
                response = client.send_message(
                    "请对需求进行只读分析，不要修改任何数据，并用中文给出分析摘要、风险点与建议。",
                    extra_params,
                    user_id=user_id,
                    trace_id=trace_id,
                    context_task_id=task_id,
                )
            except A2aTransportError as exc:
                raise self._failure(exc, task_id)
            except Exception as exc:
                raise A2aDelegationException("需求分析服务暂不可达，请稍后重试", task_id) from exc
            if response.get("error"):
                raise A2aDelegationException("需求分析服务暂不可用，请稍后重试", task_id)
            result = response.get("result") if isinstance(response.get("result"), dict) else {}

        deadline = time.monotonic() + POLL_TIMEOUT_MS / 1000.0
        polls = 0
        while True:
            state = self._state_of(result)
            if state in (TASK_STATE_COMPLETED, TASK_STATE_INPUT_REQUIRED, TASK_STATE_FAILED, TASK_STATE_AUTH_REQUIRED):
                return self._handle(state, self._analysis_of(result), task_id)
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                logger.warning("A2A 委托分析：轮询超时 workflowId=%s taskId=%s polls=%s", command.workflow_id, task_id, polls)
                raise A2aDelegationException("需求分析超时，任务已保留，可重试取回", task_id)
            time.sleep(min(POLL_MAX_SLEEP, max(POLL_MIN_SLEEP, remaining)))
            polls += 1
            try:
                polled = client.get_task(task_id, user_id=user_id, trace_id=trace_id, context_task_id=task_id)
            except A2aTransportError as exc:
                raise self._failure(exc, task_id)
            except Exception as exc:
                raise A2aDelegationException("需求分析服务暂不可达，请稍后重试", task_id) from exc
            if polled.get("error"):
                raise A2aDelegationException("需求分析服务暂不可用，请稍后重试", task_id)
            result = polled.get("result") if isinstance(polled.get("result"), dict) else {}

    @staticmethod
    def _state_of(task: dict[str, Any]) -> str:
        status = task.get("status") if isinstance(task, dict) else None
        if isinstance(status, dict):
            return str(status.get("state") or "")
        return ""

    @staticmethod
    def _analysis_of(task: dict[str, Any]) -> RequirementAnalysis | None:
        metadata = task.get("metadata") if isinstance(task, dict) else None
        if not isinstance(metadata, dict):
            return None
        raw = metadata.get("analysis")
        if not isinstance(raw, dict):
            return None
        status = str(raw.get("status") or "")
        summary = str(raw.get("summary") or "")
        if not status or not summary:
            return None
        risks = [str(item) for item in (raw.get("risks") or []) if item is not None]
        suggestions = [str(item) for item in (raw.get("suggestions") or []) if item is not None]
        return RequirementAnalysis(
            status=status,
            summary=summary,
            risks=risks,
            suggestions=suggestions,
            task_id=str(raw.get("taskId") or ""),
        )

    def _existing_task(self, client: A2aClient, task_id: str, user_id: str, trace_id: str) -> dict[str, Any] | None:
        try:
            existing = client.get_task(task_id, user_id=user_id, trace_id=trace_id, context_task_id=task_id)
        except Exception:
            return None
        if not existing or existing.get("error") or not isinstance(existing.get("result"), dict):
            return None
        task = existing["result"]
        state = self._state_of(task)
        if not state or state == TASK_STATE_FAILED:
            return None
        return task

    @staticmethod
    def _handle(state: str, analysis: RequirementAnalysis | None, task_id: str) -> RequirementAnalysis:
        if state == TASK_STATE_AUTH_REQUIRED or (
            analysis is not None and analysis.status == ANALYSIS_AUTHORIZATION_REQUIRED
        ):
            raise A2aDelegationException("需求分析需要写操作授权，已停止本次委托，请确认只读授权配置后重试", task_id)
        if state == TASK_STATE_INPUT_REQUIRED or (
            analysis is not None and analysis.status == ANALYSIS_NEEDS_CLARIFICATION
        ):
            raise A2aDelegationException("需求分析信息不足，请补充需求描述后重试", task_id)
        if analysis is None or not analysis.status or not analysis.summary:
            raise A2aDelegationException("需求分析产物暂不可用，请稍后重试", task_id)
        if state == TASK_STATE_FAILED or analysis.status == ANALYSIS_DEGRADED:
            raise A2aDelegationException("需求分析未能完成，请稍后重试", task_id)
        if analysis.status != ANALYSIS_COMPLETED:
            raise A2aDelegationException("需求分析产物暂不可用，请稍后重试", task_id)
        return analysis

    @staticmethod
    def _failure(exc: A2aTransportError, task_id: str) -> A2aDelegationException:
        if exc.kind == "TIMEOUT":
            return A2aDelegationException("需求分析超时，任务已保留，可重试取回", task_id)
        if exc.kind == "UNREACHABLE":
            if exc.status_code > 0:
                return A2aDelegationException(
                    f"需求分析服务暂不可达（状态码 {exc.status_code}），请稍后重试", task_id
                )
            return A2aDelegationException("需求分析服务暂不可达，请稍后重试", task_id)
        return A2aDelegationException("需求分析服务暂不可用，请稍后重试", task_id)


def analysis_to_markdown(analysis: RequirementAnalysis) -> str:
    lines = ["### 分析摘要", (analysis.summary or "").strip()]
    if analysis.risks:
        lines.append("")
        lines.append("### 风险点")
        lines.extend(f"- {str(risk).strip().replace(chr(10), ' ')}" for risk in analysis.risks)
    if analysis.suggestions:
        lines.append("")
        lines.append("### 建议")
        lines.extend(f"- {str(item).strip().replace(chr(10), ' ')}" for item in analysis.suggestions)
    return "\n".join(lines).strip()
