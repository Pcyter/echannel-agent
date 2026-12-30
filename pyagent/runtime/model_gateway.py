"""模型网关：5 后端（mock / dashscope / ollama / agnes / newland）、守护、审计、截断重试、用量累加。

工具调用采用模型原生 `tool_calls`（LangChain `.bind_tools()`）；`mock` 保持 Java 的回显语义。
"""

from __future__ import annotations

import json
import logging
import time
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Any, Sequence

import httpx

from pyagent.config import ProviderConfig, Settings
from pyagent.logging_setup import log_event
from pyagent.runtime.guard import PAYLOAD_MESSAGE, SECRET_MESSAGE, check_text, contains_l2_secret, payload_hash
from pyagent.runtime.guard.masker import mask_obj, mask_text

logger = logging.getLogger("pyagent.model")

TRUNCATED_FINISH_REASONS = {"length", "max_tokens", "max_output_tokens", "max_completion_tokens"}
PLATFORM_UNAVAILABLE_MESSAGE = "平台暂时不可用，请稍后重试。"
TRUNCATED_MESSAGE = "回答因长度限制被截断，建议把任务拆成几步或只问一件事后重试。"
EMPTY_OUTPUT_MESSAGE = "回答没有完整生成，请稍后重试或换个说法。"
MODEL_WARMUP = 1


@dataclass
class UsageInfo:
    prompt_tokens: int = 0
    completion_tokens: int = 0
    latency_ms: int = 0
    model: str = ""

    def add(self, other: "UsageInfo") -> "UsageInfo":
        self.prompt_tokens += other.prompt_tokens
        self.completion_tokens += other.completion_tokens
        return self

    def to_dict(self) -> dict[str, Any]:
        return {
            "promptTokens": int(self.prompt_tokens),
            "completionTokens": int(self.completion_tokens),
            "latencyMs": int(self.latency_ms),
            "model": self.model or "n/a",
        }


@dataclass
class ToolCall:
    id: str | None
    name: str
    arguments: dict[str, Any]


@dataclass
class ChatMessage:
    role: str  # system | user | assistant | tool
    content: str = ""
    tool_calls: list[ToolCall] = field(default_factory=list)
    tool_call_id: str | None = None
    tool_name: str | None = None


@dataclass
class ModelResponse:
    content: str = ""
    tool_calls: list[ToolCall] = field(default_factory=list)
    finish_reason: str | None = None
    usage: UsageInfo = field(default_factory=UsageInfo)
    provider: str = ""

    @property
    def truncated(self) -> bool:
        return (self.finish_reason or "").lower() in TRUNCATED_FINISH_REASONS


class ModelAccessDenied(Exception):
    def __init__(self, category: str, user_message: str, internal_reason: str = "", payload_bytes: int = 0):
        super().__init__(user_message)
        self.category = category
        self.user_message = user_message
        self.internal_reason = internal_reason
        self.payload_bytes = payload_bytes


class ModelOutputIncomplete(Exception):
    def __init__(self, reason: str, usage: UsageInfo, provider: str, user_message: str | None = None):
        message = user_message or (TRUNCATED_MESSAGE if reason == "TRUNCATED" else EMPTY_OUTPUT_MESSAGE)
        super().__init__(message)
        self.reason = reason
        self.usage = usage
        self.provider = provider
        self.user_message = message


class ModelCallError(Exception):
    def __init__(self, kind: str, user_message: str = PLATFORM_UNAVAILABLE_MESSAGE):
        super().__init__(user_message)
        self.kind = kind
        self.user_message = user_message


def _extract_text(content: Any) -> str:
    if content is None:
        return ""
    if isinstance(content, str):
        return content
    if isinstance(content, list):
        parts: list[str] = []
        for block in content:
            if isinstance(block, str):
                parts.append(block)
            elif isinstance(block, dict):
                if block.get("type") == "text" and isinstance(block.get("text"), str):
                    parts.append(block["text"])
                elif isinstance(block.get("text"), str):
                    parts.append(block["text"])
        return "".join(parts)
    return str(content)


def _extract_usage(ai_message: Any) -> tuple[int, int]:
    usage_meta = getattr(ai_message, "usage_metadata", None) or {}
    if isinstance(usage_meta, dict) and usage_meta:
        prompt = usage_meta.get("input_tokens", usage_meta.get("prompt_tokens", 0)) or 0
        completion = usage_meta.get("output_tokens", usage_meta.get("completion_tokens", 0)) or 0
        return int(prompt), int(completion)
    meta = getattr(ai_message, "response_metadata", None) or {}
    usage = meta.get("usage") or meta.get("token_usage") or {}
    if isinstance(usage, dict) and usage:
        prompt = usage.get("input_tokens", usage.get("prompt_tokens", 0)) or 0
        completion = usage.get("output_tokens", usage.get("completion_tokens", 0)) or 0
        return int(prompt), int(completion)
    return 0, 0


def _extract_finish(ai_message: Any) -> str | None:
    meta = getattr(ai_message, "response_metadata", None) or {}
    finish = meta.get("finish_reason") or meta.get("stop_reason")
    return str(finish) if finish is not None else None


def _normalize_tool_calls(raw_calls: Any) -> list[ToolCall]:
    calls: list[ToolCall] = []
    for index, raw in enumerate(raw_calls or []):
        if isinstance(raw, dict):
            name = raw.get("name") or (raw.get("function") or {}).get("name")
            args = raw.get("args")
            if args is None:
                args = raw.get("arguments", raw.get("input"))
            call_id = raw.get("id") or f"call_{index + 1}"
        else:
            name = getattr(raw, "name", None)
            args = getattr(raw, "args", None) or getattr(raw, "arguments", None)
            call_id = getattr(raw, "id", None) or f"call_{index + 1}"
        if not name:
            continue
        if isinstance(args, str):
            try:
                parsed = json.loads(args)
                args = parsed if isinstance(parsed, dict) else {}
            except Exception:
                args = {}
        if not isinstance(args, dict):
            args = {}
        calls.append(ToolCall(id=str(call_id), name=str(name), arguments=args))
    return calls


def _to_lc_messages(messages: Sequence[ChatMessage]) -> list[Any]:
    from langchain_core.messages import AIMessage, HumanMessage, SystemMessage, ToolMessage

    result: list[Any] = []
    for message in messages:
        if message.role == "system":
            result.append(SystemMessage(content=message.content))
        elif message.role == "user":
            result.append(HumanMessage(content=message.content))
        elif message.role == "assistant":
            if message.tool_calls:
                result.append(
                    AIMessage(
                        content=message.content or "",
                        tool_calls=[
                            {"name": call.name, "args": call.arguments, "id": call.id or f"call_{i + 1}"}
                            for i, call in enumerate(message.tool_calls)
                        ],
                    )
                )
            else:
                result.append(AIMessage(content=message.content))
        elif message.role == "tool":
            result.append(
                ToolMessage(
                    content=message.content,
                    tool_call_id=message.tool_call_id or "call_1",
                    name=message.tool_name,
                )
            )
        else:
            result.append(HumanMessage(content=message.content))
    return result


def _timeout_bundle(provider: ProviderConfig) -> httpx.Timeout:
    connect = max(0.05, provider.connect_timeout_ms / 1000.0)
    read = max(0.05, provider.read_timeout_ms / 1000.0)
    return httpx.Timeout(read, connect=connect, write=read, pool=connect)


class GuardedModelGateway:
    """统一 guarded gateway：守护 → 原始通道 → 截断重试 → 审计/诊断日志。"""

    def __init__(self, settings: Settings) -> None:
        self.settings = settings
        self.provider = settings.provider_config()

    # ------------------------------------------------------------------ #
    # 守护
    # ------------------------------------------------------------------ #
    def _guard(self, messages: Sequence[ChatMessage], *, purpose: str) -> list[ChatMessage]:
        raw_parts: list[str] = []
        for message in messages:
            raw_parts.append(message.content or "")
            for call in message.tool_calls:
                raw_parts.append(json.dumps(call.arguments or {}, ensure_ascii=False, sort_keys=True))
        raw = "\n".join(raw_parts)
        outcome = check_text(
            raw,
            max_payload_bytes=self.settings.guard_max_payload_bytes,
            default_class=self.settings.guard_default_class,
        )
        if not outcome.allowed:
            log_event(
                logger,
                "model.chat",
                logging.WARNING,
                purpose=purpose,
                channel=self.provider.name,
                outcome="blocked",
                category=outcome.category,
                payloadHash=outcome.payload_hash,
                payloadBytes=outcome.payload_bytes,
            )
            if outcome.category == "secret":
                raise ModelAccessDenied("secret", SECRET_MESSAGE, outcome.internal_reason or "secret", outcome.payload_bytes)
            raise ModelAccessDenied("payload_too_large", PAYLOAD_MESSAGE, outcome.internal_reason or "payload_too_large", outcome.payload_bytes)

        masked_messages: list[ChatMessage] = []
        for message in messages:
            masked_args_calls = [
                ToolCall(id=call.id, name=call.name, arguments=mask_obj(call.arguments))
                for call in message.tool_calls
            ]
            masked_messages.append(
                ChatMessage(
                    role=message.role,
                    content=mask_text(message.content or ""),
                    tool_calls=masked_args_calls,
                    tool_call_id=message.tool_call_id,
                    tool_name=message.tool_name,
                )
            )
        serialized = "\n".join(
            f"{m.role}:{m.content}:" + json.dumps([c.arguments for c in m.tool_calls], ensure_ascii=False)
            for m in masked_messages
        )
        size = len(serialized.encode("utf-8"))
        if size > self.settings.guard_max_payload_bytes:
            log_event(
                logger,
                "model.chat",
                logging.WARNING,
                purpose=purpose,
                channel=self.provider.name,
                outcome="blocked",
                category="payload_too_large",
                payloadHash=payload_hash(raw),
                payloadBytes=size,
            )
            raise ModelAccessDenied("payload_too_large", PAYLOAD_MESSAGE, "payload over max bytes", size)
        return masked_messages

    # ------------------------------------------------------------------ #
    # 入口
    # ------------------------------------------------------------------ #
    def chat(
        self,
        messages: Sequence[ChatMessage],
        *,
        tools: list[dict[str, Any]] | None = None,
        max_tokens: int | None = None,
        purpose: str = "dialogue",
        provider_name: str | None = None,
    ) -> ModelResponse:
        provider = self.provider
        if provider_name and provider_name != provider.name:
            # 仅用于测试/显式覆盖，不改 settings
            provider = ProviderConfig(name=provider_name, read_timeout_ms=provider.read_timeout_ms)
        masked = self._guard(messages, purpose=purpose)
        started = time.perf_counter()
        base_max = int(max_tokens or self.settings.model_max_tokens)

        if provider.name == "mock":
            response = self._mock_call(masked)
            elapsed_ms = int((time.perf_counter() - started) * 1000)
            response.usage.latency_ms = elapsed_ms
            self._audit(purpose, provider, masked, response, elapsed_ms)
            return response

        effective_max = base_max
        attempt = 1
        total_usage = UsageInfo(model=provider.model)
        while True:
            attempt_started = time.perf_counter()
            try:
                if provider.name == "ollama":
                    content, tool_calls, finish, prompt_tokens, completion_tokens = self._ollama_call(
                        provider, masked, tools, effective_max
                    )
                else:
                    content, tool_calls, finish, prompt_tokens, completion_tokens = self._langchain_call(
                        provider, masked, tools, effective_max
                    )
            except ModelCallError:
                self._audit(purpose, provider, masked, None, int((time.perf_counter() - started) * 1000), outcome="failed")
                raise
            except Exception as exc:  # 归入平台暂时不可用，不向用户泄露内部细节
                kind = "timeout" if self._is_timeout(exc) else "unavailable"
                logger.warning(
                    "model.call.failed channel=%s purpose=%s errorType=%s latMs=%s",
                    provider.name,
                    purpose,
                    type(exc).__name__,
                    int((time.perf_counter() - started) * 1000),
                )
                self._audit(purpose, provider, masked, None, int((time.perf_counter() - started) * 1000), outcome="error")
                raise ModelCallError(kind, PLATFORM_UNAVAILABLE_MESSAGE) from exc

            elapsed_ms = int((time.perf_counter() - attempt_started) * 1000)
            attempt_usage = UsageInfo(
                prompt_tokens=prompt_tokens,
                completion_tokens=completion_tokens,
                latency_ms=elapsed_ms,
                model=provider.model,
            )
            total_usage.add(attempt_usage)
            total_usage.latency_ms = int((time.perf_counter() - started) * 1000)
            truncated = (finish or "").lower() in TRUNCATED_FINISH_REASONS
            logger.info(
                "model.call channel=%s purpose=%s attempt=%s finish=%s promptTokens=%s completionTokens=%s truncated=%s latMs=%s",
                provider.name,
                purpose,
                attempt,
                finish,
                prompt_tokens,
                completion_tokens,
                truncated,
                elapsed_ms,
            )

            if truncated:
                can_retry = (
                    provider.strict_output
                    and attempt == 1
                    and provider.retry_max_tokens > effective_max
                    and elapsed_ms <= provider.retry_budget_ms
                )
                if can_retry:
                    effective_max = max(provider.retry_max_tokens, effective_max * 2)
                    attempt = 2
                    continue
                response = ModelResponse(
                    content=content,
                    tool_calls=tool_calls,
                    finish_reason=finish,
                    usage=total_usage,
                    provider=provider.name,
                )
                self._audit(purpose, provider, masked, response, total_usage.latency_ms, outcome="truncated")
                raise ModelOutputIncomplete("TRUNCATED", total_usage, provider.name)

            if not (content or "").strip() and not tool_calls:
                response = ModelResponse(content="", tool_calls=[], finish_reason=finish, usage=total_usage, provider=provider.name)
                self._audit(purpose, provider, masked, response, total_usage.latency_ms, outcome="empty")
                raise ModelOutputIncomplete("EMPTY", total_usage, provider.name)

            response = ModelResponse(
                content=content or "",
                tool_calls=tool_calls,
                finish_reason=finish,
                usage=total_usage,
                provider=provider.name,
            )
            self._audit(purpose, provider, masked, response, total_usage.latency_ms)
            return response

    # ------------------------------------------------------------------ #
    # 审计
    # ------------------------------------------------------------------ #
    def _audit(
        self,
        purpose: str,
        provider: ProviderConfig,
        masked: Sequence[ChatMessage],
        response: ModelResponse | None,
        latency_ms: int,
        *,
        outcome: str = "ok",
    ) -> None:
        raw = "\n".join(message.content for message in masked)
        usage = response.usage if response else UsageInfo(latency_ms=latency_ms, model=provider.model)
        log_event(
            logger,
            "model.chat",
            logging.INFO,
            purpose=purpose,
            channel=provider.name,
            outcome=outcome,
            payloadHash=payload_hash(raw),
            payloadBytes=len(raw.encode("utf-8")),
            promptTokens=int(usage.prompt_tokens),
            completionTokens=int(usage.completion_tokens),
            latMs=int(latency_ms),
        )

    @staticmethod
    def _is_timeout(exc: BaseException) -> bool:
        if isinstance(exc, httpx.TimeoutException):
            return True
        name = type(exc).__name__.lower()
        return "timeout" in name

    # ------------------------------------------------------------------ #
    # mock
    # ------------------------------------------------------------------ #
    @staticmethod
    def _mock_call(messages: Sequence[ChatMessage]) -> ModelResponse:
        last = messages[-1].content if messages else ""
        single = " ".join((last or "").split())
        excerpt = single if len(single) <= 80 else single[:80] + "..."
        now = datetime.now(timezone.utc).isoformat()
        content = (
            "[MOCK] 模型通道为本地模拟，未调用真实大模型。\n"
            f"收到内容长度：{len(last)} 字符。\n"
            f"请求摘要：{excerpt}\n"
            f"当前时间：{now}\n"
        )
        usage = UsageInfo(
            prompt_tokens=max(1, len(last) // 4),
            completion_tokens=max(1, len(content) // 4),
            model="mock",
        )
        return ModelResponse(content=content, tool_calls=[], finish_reason="stop", usage=usage, provider="mock")

    # ------------------------------------------------------------------ #
    # LangChain provider（dashscope / agnes / newland）
    # ------------------------------------------------------------------ #
    def _langchain_call(
        self,
        provider: ProviderConfig,
        messages: Sequence[ChatMessage],
        tools: list[dict[str, Any]] | None,
        max_tokens: int,
    ) -> tuple[str, list[ToolCall], str | None, int, int]:
        lc_messages = _to_lc_messages(messages)
        timeout = _timeout_bundle(provider)
        connect = timeout.connect or 3.0
        read = timeout.read or 60.0
        if provider.name == "dashscope":
            from langchain_openai import ChatOpenAI

            kwargs: dict[str, Any] = {
                "model": provider.model,
                "base_url": provider.base_url,
                "api_key": provider.api_key or "sk-placeholder",
                "max_tokens": max_tokens,
                "max_retries": 0,
                "temperature": 0,
            }
            if "request_timeout" in ChatOpenAI.model_fields:
                try:
                    import httpx2

                    kwargs["request_timeout"] = httpx2.Timeout(read, connect=connect, write=read, pool=connect)
                except ImportError:
                    kwargs["request_timeout"] = read
            else:
                kwargs["timeout"] = timeout
            model = ChatOpenAI(**kwargs)
        else:
            from langchain_anthropic import ChatAnthropic

            base = (provider.base_url or "").rstrip("/")
            if base.endswith("/v1"):
                base = base[:-3]
            headers = {"anthropic-version": provider.anthropic_version}
            if provider.name == "newland":
                headers["Authorization"] = f"Bearer {provider.auth_token}"
            kwargs = {
                "model": provider.model,
                "base_url": base,
                "api_key": provider.auth_token if provider.name == "newland" else provider.api_key,
                "max_tokens": max_tokens,
                "default_headers": headers,
                "max_retries": 0,
                "temperature": 0,
            }
            if "default_request_timeout" in ChatAnthropic.model_fields:
                import anthropic

                kwargs["default_request_timeout"] = anthropic.Timeout(read, connect=connect, write=read, pool=connect)
            else:
                kwargs["timeout"] = timeout
            model = ChatAnthropic(**kwargs)
        if tools:
            model = model.bind_tools(tools)
        ai_message = model.invoke(lc_messages)
        content = _extract_text(getattr(ai_message, "content", ""))
        raw_calls = getattr(ai_message, "tool_calls", None) or []
        tool_calls = _normalize_tool_calls(raw_calls)
        finish = _extract_finish(ai_message)
        prompt_tokens, completion_tokens = _extract_usage(ai_message)
        return content, tool_calls, finish, prompt_tokens, completion_tokens

    # ------------------------------------------------------------------ #
    # Ollama 原生 /api/chat
    # ------------------------------------------------------------------ #
    def _ollama_call(
        self,
        provider: ProviderConfig,
        messages: Sequence[ChatMessage],
        tools: list[dict[str, Any]] | None,
        max_tokens: int,
    ) -> tuple[str, list[ToolCall], str | None, int, int]:
        url = provider.base_url.rstrip("/") + "/api/chat"
        payload_messages: list[dict[str, Any]] = []
        for message in messages:
            entry: dict[str, Any] = {"role": message.role, "content": message.content}
            if message.role == "assistant" and message.tool_calls:
                entry["tool_calls"] = [
                    {"function": {"name": call.name, "arguments": call.arguments}} for call in message.tool_calls
                ]
            if message.role == "tool" and message.tool_name:
                entry["tool_name"] = message.tool_name
            payload_messages.append(entry)
        body: dict[str, Any] = {
            "model": provider.model,
            "messages": payload_messages,
            "stream": False,
            "options": {"num_predict": max_tokens},
        }
        if tools:
            body["tools"] = tools
        timeout = _timeout_bundle(provider)
        with httpx.Client(timeout=timeout) as client:
            resp = client.post(url, json=body, headers={"X-Trace-Id": "-"})
            resp.raise_for_status()
            data = resp.json()
        message = data.get("message") or {}
        content = message.get("content") or ""
        finish = data.get("done_reason") or ("stop" if data.get("done") else None)
        prompt_tokens = int(data.get("prompt_eval_count") or 0)
        completion_tokens = int(data.get("eval_count") or 0)
        raw_calls = message.get("tool_calls") or []
        calls: list[ToolCall] = []
        for index, raw in enumerate(raw_calls):
            fn = raw.get("function") if isinstance(raw, dict) else None
            if not isinstance(fn, dict):
                continue
            args = fn.get("arguments") or {}
            if isinstance(args, str):
                try:
                    args = json.loads(args)
                except Exception:
                    args = {}
            if isinstance(args, dict):
                calls.append(ToolCall(id=f"call_{index + 1}", name=str(fn.get("name") or ""), arguments=args))
        return content, [c for c in calls if c.name], finish, prompt_tokens, completion_tokens
