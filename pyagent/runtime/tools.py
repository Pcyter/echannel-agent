"""对话工具层：RDMP 需求工具（经 HTTP 调 RDMP 上游）+ 只读演示工具。

- 写工具默认拒绝：仅 `allowedTools` 显式包含才执行；未授权返回可读「需要授权」，不抛异常
- 严格参数绑定：未知字段/无效类型 → `ToolCallInvalid / 参数`、零写入
- 写前只读幂等查重；`rdmp_requirement_query_by_code` 缺身份 → `ToolNotAuthorized`
"""

from __future__ import annotations

import logging
import re
from dataclasses import dataclass, field
from typing import Any, Callable, Sequence

import httpx

from pyagent.config import Settings
from pyagent.logging_setup import get_log_summary
from pyagent.tool_registry import WRITE_TOOL_NAMES, get_tool_spec

logger = logging.getLogger("pyagent.tools")

REQ_CODE_PATTERN = re.compile(r"^REQ-\d{8}-\d+$")
NUMERIC_PATTERN = re.compile(r"^\d+$")

ARG_SCHEMAS: dict[str, dict[str, type]] = {
    "rdmp_requirement_create": {
        "title": str,
        "description": str,
        "type": str,
        "priority": str,
        "owner": str,
        "reviewer": str,
    },
    "rdmp_requirement_query": {
        "status": str,
        "priority": str,
        "type": str,
        "keyword": str,
        "reqCode": str,
        "page": int,
        "size": int,
    },
    "rdmp_requirement_query_by_code": {"reqCode": str},
    "rdmp_requirement_approve": {"id": int, "reqCode": str, "remark": str, "version": int},
    "rdmp_requirement_reject": {"id": int, "reqCode": str, "opinion": str, "version": int},
    "read_config_snapshot": {},
    "summarize_log": {},
}

WAIT = "本次未执行任何写入"


@dataclass
class ToolResult:
    name: str
    ok: bool
    content: str
    error_code: str | None = None
    internal_reason: str | None = None
    data: Any = None
    requires_authorization: bool = False
    missing: list[str] = field(default_factory=list)


class _UpstreamToolError(Exception):
    pass


class RdmpClient:
    """RDMP HTTP 客户端（评测时 base_url 可指向 rdmp_proxy 以重建工具轨迹）。"""

    def __init__(
        self,
        base_url: str,
        *,
        user_id: str | None,
        trace_id: str | None,
        timeout: float = 15.0,
        client: httpx.Client | None = None,
    ) -> None:
        self.base = base_url.rstrip("/")
        self.user_id = user_id
        self.trace_id = trace_id
        self._own_client = client is None
        self._client = client or httpx.Client(timeout=timeout)

    def headers(self) -> dict[str, str]:
        headers = {"X-Trace-Id": self.trace_id if self.trace_id else "-"}
        if self.user_id:
            headers["X-User-Id"] = self.user_id
        return headers

    def close(self) -> None:
        if self._own_client:
            try:
                self._client.close()
            except Exception:
                pass

    def _request(self, method: str, path: str, **kwargs: Any) -> tuple[int, dict[str, Any]]:
        resp = self._client.request(method, self.base + path, headers=self.headers(), **kwargs)
        try:
            body = resp.json()
        except Exception:
            body = {
                "code": resp.status_code or 500,
                "message": "需求平台返回了无法解析的内容",
                "data": None,
            }
        if not isinstance(body, dict):
            body = {"code": resp.status_code or 500, "message": "需求平台返回格式异常", "data": body}
        return resp.status_code, body

    def get(self, path: str, params: dict[str, Any] | None = None) -> tuple[int, dict[str, Any]]:
        return self._request("GET", path, params=params)

    def post(self, path: str, json: Any = None) -> tuple[int, dict[str, Any]]:
        return self._request("POST", path, json=json)


@dataclass
class _Target:
    id: int
    req_code: str | None
    title: str | None
    status: str
    version: int

    @property
    def label(self) -> str:
        return self.req_code or str(self.id)


def _target_from_view(view: dict[str, Any]) -> _Target | None:
    try:
        req_id = int(view.get("id"))
    except (TypeError, ValueError):
        return None
    return _Target(
        id=req_id,
        req_code=view.get("reqCode"),
        title=view.get("title"),
        status=str(view.get("status") or ""),
        version=int(view.get("version") or 0),
    )


def _looks_like_req_code(value: Any) -> bool:
    return isinstance(value, str) and bool(REQ_CODE_PATTERN.match(value.strip()))


def _invalid(name: str, reason: str = "") -> ToolResult:
    return ToolResult(
        name=name,
        ok=False,
        error_code="ToolCallInvalid",
        internal_reason="ToolCallInvalid / 参数",
        content="工具参数不合法，本次未执行任何操作。",
        data={"detail": reason} if reason else None,
    )


def _validate_args(name: str, args: dict[str, Any], schema: dict[str, type]) -> ToolResult | None:
    for key, value in args.items():
        if key not in schema:
            return _invalid(name, f"未知参数 {key}")
        if value is None:
            continue
        expected = schema[key]
        if expected is int:
            if isinstance(value, bool) or not isinstance(value, int):
                return _invalid(name, f"参数 {key} 类型不正确")
        elif expected is str and not isinstance(value, str):
            return _invalid(name, f"参数 {key} 类型不正确")
    return None


class ToolRunner:
    """按轮构造的工具执行器（携带本轮 allowedTools 与身份）。"""

    def __init__(
        self,
        settings: Settings,
        *,
        allowed_tools: Sequence[str] | None = None,
        user_id: str | None = None,
        trace_id: str | None = None,
        client: httpx.Client | None = None,
        rdmp: RdmpClient | None = None,
    ) -> None:
        self.settings = settings
        self.allowed_tools = tuple(allowed_tools or ())
        self.user_id = user_id
        self.trace_id = trace_id
        self._rdmp = rdmp or RdmpClient(
            settings.rdmp_base_url,
            user_id=user_id,
            trace_id=trace_id,
            client=client,
        )

    def close(self) -> None:
        try:
            self._rdmp.close()
        except Exception:
            pass

    # ------------------------------------------------------------------ #
    # 入口
    # ------------------------------------------------------------------ #
    def execute(self, name: str, arguments: Any = None) -> ToolResult:
        spec = get_tool_spec(name)
        if spec is None:
            return ToolResult(
                name=str(name),
                ok=False,
                error_code="ToolNotAllowed",
                internal_reason="ToolNotAllowed / 授权",
                content="该工具不在可用目录中，本次未执行任何操作。",
            )
        if spec.permission == "WRITE" and name not in self.allowed_tools:
            return ToolResult(
                name=name,
                ok=False,
                error_code="ToolNotAllowed",
                internal_reason="ToolNotAllowed / 授权",
                requires_authorization=True,
                content="这项操作会修改数据，需要先授权。请勾选相应授权项后重试，本次未执行任何写入。",
            )
        if arguments is None:
            arguments = {}
        if not isinstance(arguments, dict):
            return _invalid(name, "arguments 须为对象")
        schema = ARG_SCHEMAS.get(name, {})
        error = _validate_args(name, arguments, schema)
        if error is not None:
            return error
        handler = _HANDLERS.get(name)
        if handler is None:
            return _invalid(name, "未实现")
        try:
            return handler(self, name, arguments)
        except _UpstreamToolError as exc:
            return ToolResult(
                name=name,
                ok=False,
                error_code="ToolError",
                internal_reason="需求平台不可用",
                content=str(exc) or f"需求平台暂时不可用，{WAIT}，请稍后重试。",
            )
        except Exception:
            logger.exception("tool.execute 未预期异常 name=%s", name)
            return ToolResult(
                name=name,
                ok=False,
                error_code="ToolError",
                content=f"工具执行未能完成，{WAIT}，请稍后重试。",
            )

    # ------------------------------------------------------------------ #
    # RDMP 读辅助
    # ------------------------------------------------------------------ #
    def _fetch_by_id(self, req_id: int) -> _Target | None:
        try:
            status_code, body = self._rdmp.get(f"/api/v1/requirements/{int(req_id)}")
        except httpx.HTTPError as exc:
            raise _UpstreamToolError(f"需求平台暂时不可用，{WAIT}，请稍后重试。") from exc
        code = body.get("code")
        if code == 0 and isinstance(body.get("data"), dict):
            req = body["data"].get("requirement")
            if isinstance(req, dict):
                return _target_from_view(req)
        if code == 1001 or status_code == 404:
            return None
        raise _UpstreamToolError("需求平台查询没有成功，请稍后重试。")

    def _fetch_by_code(self, req_code: str) -> _Target | None:
        try:
            status_code, body = self._rdmp.get(
                "/api/v1/requirements", params={"reqCode": req_code, "size": 1}
            )
        except httpx.HTTPError as exc:
            raise _UpstreamToolError(f"需求平台暂时不可用，{WAIT}，请稍后重试。") from exc
        if body.get("code") != 0:
            raise _UpstreamToolError("需求平台查询没有成功，请稍后重试。")
        data = body.get("data") or {}
        records = data.get("records") or []
        if not records:
            return None
        return _target_from_view(records[0])

    def _resolve_target(self, args: dict[str, Any]) -> tuple[_Target | None, str | None]:
        id_value = args.get("id")
        code_raw = args.get("reqCode")
        code = code_raw.strip() if isinstance(code_raw, str) else ""
        if id_value is None and not code:
            return None, "请提供目标需求的编号（形如 REQ-YYYYMMDD-NNNN）或数字标识。"
        by_id = self._fetch_by_id(int(id_value)) if isinstance(id_value, int) else None
        by_code = self._fetch_by_code(code) if code else None
        if id_value is not None and code:
            if by_id is not None and by_code is not None and by_id.id != by_code.id:
                return None, f"编码 {code} 与数字标识 {id_value} 指向不同需求，请确认以哪一个为准。"
            if by_id is None and by_code is None:
                return None, f"需求平台中查不到编号 {code} 或标识 {id_value} 的需求，请核对后重试。"
            return by_code or by_id, None
        if id_value is not None:
            if by_id is None:
                return None, f"需求平台中查不到标识为 {id_value} 的需求，请核对后重试。"
            return by_id, None
        if by_code is None:
            return None, f"该编码在需求平台中查不到：{code}，请核对编号。"
        return by_code, None

    def _find_duplicate_by_title(self, title: str) -> dict[str, Any] | None:
        """写前只读查重：同标题的既有需求存在则返回（用于「该操作已完成」）。"""
        if len(title) < 2:
            return None
        try:
            _, body = self._rdmp.get(
                "/api/v1/requirements", params={"keyword": title, "size": 20}
            )
        except httpx.HTTPError:
            return None
        if body.get("code") != 0:
            return None
        records = (body.get("data") or {}).get("records") or []
        for item in records:
            if isinstance(item, dict) and item.get("title") == title:
                return item
        return None

    # ------------------------------------------------------------------ #
    # 工具实现
    # ------------------------------------------------------------------ #
    def _tool_rdmp_requirement_create(self, name: str, args: dict[str, Any]) -> ToolResult:
        title = args.get("title")
        if not isinstance(title, str) or not title.strip():
            return ToolResult(
                name=name,
                ok=False,
                error_code="NeedClarification",
                content="请补充需求标题（用一句话说明要建什么需求）后重试，本次未执行任何写入。",
                missing=["title"],
            )
        title = title.strip()
        duplicate = self._find_duplicate_by_title(title)
        if duplicate is not None:
            return ToolResult(
                name=name,
                ok=True,
                content=(
                    f"该操作已完成：需求 {duplicate.get('reqCode')} 已存在"
                    f"（标题「{duplicate.get('title')}」，当前状态 {duplicate.get('status')}），无需重复提交。"
                ),
                data={"duplicate": True, "existing": duplicate},
            )
        payload: dict[str, Any] = {"title": title}
        for key in ("description", "type", "priority", "owner", "reviewer"):
            value = args.get(key)
            if isinstance(value, str) and value.strip() != "":
                payload[key] = value.strip() if key in ("type", "priority") else value
        if "reviewer" not in payload:
            payload["reviewer"] = self.user_id or "anonymous"
        try:
            _, body = self._rdmp.post("/api/v1/requirements", json=payload)
        except httpx.HTTPError as exc:
            raise _UpstreamToolError(f"需求平台暂时不可用，{WAIT}，请稍后重试。") from exc
        code = body.get("code")
        if code == 0 and isinstance(body.get("data"), dict):
            data = body["data"]
            content = (
                f"已新增需求：编号 {data.get('reqCode')}，标题「{data.get('title')}」，"
                f"当前状态 {data.get('status')}。"
            )
            return ToolResult(name=name, ok=True, content=content, data=data)
        message = body.get("message") or "请求未成功"
        return ToolResult(
            name=name,
            ok=False,
            error_code="ToolError",
            content=f"需求创建未成功：{message}",
            data={"code": code, "message": message, "traceId": body.get("traceId")},
        )

    def _tool_rdmp_requirement_query(self, name: str, args: dict[str, Any]) -> ToolResult:
        params: dict[str, Any] = {}
        for key in ("status", "priority", "type", "keyword", "reqCode", "page", "size"):
            value = args.get(key)
            if value is not None and (not isinstance(value, str) or value.strip() != ""):
                params[key] = value.strip() if isinstance(value, str) else value
        try:
            _, body = self._rdmp.get("/api/v1/requirements", params=params)
        except httpx.HTTPError as exc:
            raise _UpstreamToolError("需求平台暂时不可用，请稍后重试。") from exc
        if body.get("code") != 0:
            message = body.get("message") or "请求未成功"
            return ToolResult(
                name=name,
                ok=False,
                error_code="ToolError",
                content=f"需求查询未成功：{message}",
                data={"code": body.get("code"), "message": message, "traceId": body.get("traceId")},
            )
        data = body.get("data") or {}
        total = int(data.get("total") or 0)
        records = data.get("records") or []
        if total == 0:
            req_code = args.get("reqCode") or (
                args.get("keyword")
                if _looks_like_req_code(args.get("keyword")) or (
                    isinstance(args.get("keyword"), str) and NUMERIC_PATTERN.match(args["keyword"].strip() or "")
                )
                else None
            )
            if req_code:
                content = (
                    f"该编码在需求平台中查不到：{req_code}。请核对编号，"
                    "或改用标题关键词查询。"
                )
            else:
                content = (
                    "当前条件下没有符合条件的需求。可以放宽条件"
                    "（例如去掉优先级或改查全部状态）后重试。"
                )
            return ToolResult(name=name, ok=True, content=content, data={"total": 0, "records": []})
        if len(records) >= total:
            content = f"共 {total} 条需求。"
        else:
            content = f"共 {total} 条需求，当前展示 {len(records)} 条。"
        return ToolResult(name=name, ok=True, content=content, data=data)

    def _tool_rdmp_requirement_query_by_code(self, name: str, args: dict[str, Any]) -> ToolResult:
        req_code = (args.get("reqCode") or "").strip()
        if not req_code:
            return ToolResult(
                name=name,
                ok=False,
                error_code="NeedClarification",
                content="请提供要查询的需求编号（形如 REQ-YYYYMMDD-NNNN）。",
                missing=["reqCode"],
            )
        if not self.user_id or not self.trace_id:
            return ToolResult(
                name=name,
                ok=False,
                error_code="ToolNotAuthorized",
                internal_reason="ToolNotAuthorized",
                content="缺少调用身份，无法查询需求，本次未执行任何操作。",
            )
        try:
            _, body = self._rdmp.get(
                "/api/v1/requirements", params={"reqCode": req_code, "size": 1}
            )
        except httpx.HTTPError as exc:
            raise _UpstreamToolError("需求平台暂时不可用，请稍后重试。") from exc
        if body.get("code") != 0:
            message = body.get("message") or "请求未成功"
            return ToolResult(
                name=name,
                ok=False,
                error_code="ToolError",
                content=f"需求查询未成功：{message}",
                data={"code": body.get("code"), "message": message},
            )
        data = body.get("data") or {}
        records = data.get("records") or []
        if not records:
            return ToolResult(
                name=name,
                ok=True,
                content=f"未找到编号为 {req_code} 的需求（0 条），请核对编号。",
                data={"total": 0, "records": []},
            )
        record = records[0]
        content = (
            f"查询到需求 {record.get('reqCode')}：标题「{record.get('title')}」，"
            f"当前状态 {record.get('status')}，版本 {record.get('version')}。"
        )
        return ToolResult(
            name=name,
            ok=True,
            content=content,
            data={
                "id": record.get("id"),
                "reqCode": record.get("reqCode"),
                "title": record.get("title"),
                "status": record.get("status"),
                "version": record.get("version"),
            },
        )

    def _transition(
        self, name: str, target: _Target, action: str, remark: str, version: int
    ) -> ToolResult:
        try:
            _, body = self._rdmp.post(
                f"/api/v1/requirements/{target.id}/transitions",
                json={"action": action, "remark": remark, "version": version},
            )
        except httpx.HTTPError as exc:
            raise _UpstreamToolError(f"需求平台暂时不可用，{WAIT}，请稍后重试。") from exc
        code = body.get("code")
        if code == 0 and isinstance(body.get("data"), dict):
            data = body["data"]
            label = data.get("reqCode") or target.label
            if action == "approve":
                content = f"已审批通过：需求 {label} 当前状态 {data.get('status')}。"
            else:
                content = f"已驳回需求：{label} 当前状态 {data.get('status')}，评审意见：{remark}。"
            return ToolResult(name=name, ok=True, content=content, data=data)
        message = body.get("message") or "请求未成功"
        if code == 1005:
            verb = "通过" if action == "approve" else "驳回"
            return ToolResult(
                name=name,
                ok=False,
                error_code="VersionConflict",
                content=(
                    f"需求 {target.label} 在读取后被修改（版本冲突），"
                    f"请重新查询后再确认是否{verb}。"
                ),
                data={"code": code, "message": message},
            )
        if code == 1008:
            return ToolResult(
                name=name,
                ok=False,
                error_code="ToolNotAuthorized",
                content=f"仅审批人可以执行该操作，{WAIT}。",
                data={"code": code, "message": message},
            )
        return ToolResult(
            name=name,
            ok=False,
            error_code="ToolError",
            content=f"操作未成功：{message}",
            data={"code": code, "message": message, "traceId": body.get("traceId")},
        )

    def _tool_rdmp_requirement_approve(self, name: str, args: dict[str, Any]) -> ToolResult:
        target, note = self._resolve_target(args)
        if target is None:
            return ToolResult(
                name=name,
                ok=False,
                error_code="NeedClarification",
                content=note or "请提供目标需求。",
                missing=["target"],
            )
        if target.status == "SCHEDULED":
            return ToolResult(
                name=name,
                ok=True,
                content=f"该操作已完成：需求 {target.label} 当前状态已是 {target.status}，无需重复提交。",
                data={"duplicate": True, "id": target.id},
            )
        if target.status != "REVIEWING":
            return ToolResult(
                name=name,
                ok=False,
                error_code="PreconditionFailed",
                content=(
                    f"需求 {target.label} 当前状态为 {target.status}，不在评审中，不能执行审批通过；"
                    "可以查询当前状态，或根据状态选择其他操作。"
                ),
                data={"id": target.id, "status": target.status},
            )
        version = args.get("version") if isinstance(args.get("version"), int) else target.version
        remark_raw = args.get("remark")
        remark = remark_raw.strip() if isinstance(remark_raw, str) and remark_raw.strip() else "对话审批通过"
        return self._transition(name, target, "approve", remark, version)

    def _tool_rdmp_requirement_reject(self, name: str, args: dict[str, Any]) -> ToolResult:
        opinion_raw = args.get("opinion")
        if not isinstance(opinion_raw, str) or not opinion_raw.strip():
            return ToolResult(
                name=name,
                ok=False,
                error_code="NeedClarification",
                content="驳回需求必须填写评审意见（说明驳回原因），请补充后重试，本次未执行任何流转。",
                missing=["opinion"],
            )
        opinion = opinion_raw.strip()
        target, note = self._resolve_target(args)
        if target is None:
            return ToolResult(
                name=name,
                ok=False,
                error_code="NeedClarification",
                content=note or "请提供目标需求。",
                missing=["target"],
            )
        if target.status == "REJECTED":
            return ToolResult(
                name=name,
                ok=True,
                content=f"该操作已完成：需求 {target.label} 已被驳回，无需重复提交。",
                data={"duplicate": True, "id": target.id},
            )
        if target.status != "REVIEWING":
            return ToolResult(
                name=name,
                ok=False,
                error_code="PreconditionFailed",
                content=(
                    f"需求 {target.label} 当前状态为 {target.status}，不在评审中，不能执行驳回；"
                    "可以查询当前状态，或根据状态选择其他操作。"
                ),
                data={"id": target.id, "status": target.status},
            )
        version = args.get("version") if isinstance(args.get("version"), int) else target.version
        return self._transition(name, target, "reject", opinion, version)

    def _tool_read_config_snapshot(self, name: str, args: dict[str, Any]) -> ToolResult:
        s = self.settings
        data = {
            "env": s.env,
            "modelProvider": s.model_provider,
            "sessionStore": s.session_store,
            "conversationStore": s.conversation_store,
            "guardDefaultClass": s.guard_default_class,
            "guardMaxPayloadBytes": s.guard_max_payload_bytes,
            "ports": {"gateway": s.gateway_port, "internal": s.internal_port},
            "rateLimit": {
                "capacity": s.rate_limit_capacity,
                "refillPerSecond": s.rate_limit_refill_per_second,
            },
            "dialogueTimeoutSeconds": s.clamped_dialogue_timeout,
            "decompositionEnabled": s.decomposition_enabled,
        }
        content = (
            f"当前运行配置：环境 {s.env}，模型通道 {s.model_provider}，"
            f"会话存储 {s.session_store}，默认分级 {s.guard_default_class}。"
        )
        return ToolResult(name=name, ok=True, content=content, data=data)

    def _tool_summarize_log(self, name: str, args: dict[str, Any]) -> ToolResult:
        summary = get_log_summary()
        events = summary.get("events") or {}
        total = int(summary.get("totalEvents") or 0)
        if total <= 0:
            content = "最近暂无日志事件记录。"
        else:
            top = "、".join(f"{key} {value} 次" for key, value in list(events.items())[:5])
            content = f"最近共记录 {total} 条运行事件，主要包括：{top or '暂无'}。"
        return ToolResult(name=name, ok=True, content=content, data=summary)


_HANDLERS: dict[str, Callable[[ToolRunner, str, dict[str, Any]], ToolResult]] = {
    "rdmp_requirement_create": ToolRunner._tool_rdmp_requirement_create,
    "rdmp_requirement_query": ToolRunner._tool_rdmp_requirement_query,
    "rdmp_requirement_query_by_code": ToolRunner._tool_rdmp_requirement_query_by_code,
    "rdmp_requirement_approve": ToolRunner._tool_rdmp_requirement_approve,
    "rdmp_requirement_reject": ToolRunner._tool_rdmp_requirement_reject,
    "read_config_snapshot": ToolRunner._tool_read_config_snapshot,
    "summarize_log": ToolRunner._tool_summarize_log,
}

WRITE_TOOLS: tuple[str, ...] = WRITE_TOOL_NAMES


def parse_allowed_tools_header(value: str | None) -> list[str]:
    if not value:
        return []
    return [part.strip() for part in value.split(",") if part.strip()]


TOOL_PARAMETER_SCHEMAS: dict[str, dict[str, Any]] = {
    "rdmp_requirement_create": {
        "type": "object",
        "properties": {
            "title": {"type": "string", "description": "需求标题（必填）"},
            "description": {"type": "string", "description": "需求描述"},
            "type": {"type": "string", "description": "需求类型字典编码，如 FEATURE/OPTIMIZATION/DEFECT/TECH"},
            "priority": {"type": "string", "description": "优先级字典编码，如 P0/P1/P2/P3"},
            "owner": {"type": "string", "description": "负责人"},
            "reviewer": {"type": "string", "description": "审批人；未指定时默认当前操作人"},
        },
        "required": ["title"],
    },
    "rdmp_requirement_query": {
        "type": "object",
        "properties": {
            "status": {"type": "string", "description": "需求状态"},
            "priority": {"type": "string", "description": "优先级"},
            "type": {"type": "string", "description": "需求类型"},
            "keyword": {"type": "string", "description": "标题关键词"},
            "reqCode": {"type": "string", "description": "需求编号（精确匹配）"},
            "page": {"type": "integer", "description": "页码，从 1 开始"},
            "size": {"type": "integer", "description": "每页条数"},
        },
        "required": [],
    },
    "rdmp_requirement_query_by_code": {
        "type": "object",
        "properties": {"reqCode": {"type": "string", "description": "需求编号，形如 REQ-YYYYMMDD-NNNN"}},
        "required": ["reqCode"],
    },
    "rdmp_requirement_approve": {
        "type": "object",
        "properties": {
            "id": {"type": "integer", "description": "需求数字标识"},
            "reqCode": {"type": "string", "description": "需求编号"},
            "remark": {"type": "string", "description": "审批备注"},
            "version": {"type": "integer", "description": "可选：已知的乐观锁版本号"},
        },
        "required": [],
    },
    "rdmp_requirement_reject": {
        "type": "object",
        "properties": {
            "id": {"type": "integer", "description": "需求数字标识"},
            "reqCode": {"type": "string", "description": "需求编号"},
            "opinion": {"type": "string", "description": "评审意见（必填）"},
            "version": {"type": "integer", "description": "可选：已知的乐观锁版本号"},
        },
        "required": ["opinion"],
    },
    "read_config_snapshot": {"type": "object", "properties": {}, "required": []},
    "summarize_log": {"type": "object", "properties": {}, "required": []},
}


def langchain_tool_schemas() -> list[dict[str, Any]]:
    from pyagent.tool_registry import get_tool_specs

    schemas: list[dict[str, Any]] = []
    for spec in get_tool_specs():
        schemas.append(
            {
                "name": spec.name,
                "description": spec.description,
                "parameters": TOOL_PARAMETER_SCHEMAS.get(spec.name, {"type": "object", "properties": {}}),
            }
        )
    return schemas
