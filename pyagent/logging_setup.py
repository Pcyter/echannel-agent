"""日志基础设施：traceId 注入、落盘脱敏与会话/事件日志工具。"""

from __future__ import annotations

import logging
import re
import sys
import threading
import time
from collections import Counter, deque

from pyagent.tracing import current_trace_id

_configured = False
_event_lock = threading.Lock()
LOG_EVENT_COUNTS: Counter[str] = Counter()
RECENT_EVENTS: deque[tuple[float, str]] = deque(maxlen=50)

# 身份证（18 位，末位可 X）→ 保留前 6 后 4
_ID_RE = re.compile(r"(?<!\d)(\d{6})\d{8}(\d{3}[\dXx])(?![\dXx])")
# 手机号（11 位）→ 保留前 3 后 4
_PHONE_RE = re.compile(r"(?<!\d)(1[3-9]\d)\d{4}(\d{4})(?!\d)")
# 座机 0xx(x)-xxxxxxx
_LANDLINE_RE = re.compile(r"(?<!\d)(0\d{2,3})-?(\d{3})\d{4}(?!\d)")
# 银行卡（16–19 位）→ 保留前 4 后 4
_BANK_RE = re.compile(r"(?<!\d)(\d{4})\d{8,11}(\d{4})(?!\d)")
# 带标签的姓名/地址：整体掩码
_LABELED_RE = re.compile(r"(姓名|地址|name|address)\s*[:：=]\s*([^\s,;，；]+)", re.IGNORECASE)

# 任何级别都必须脱敏的密钥类内容
_BEARER_RE = re.compile(r"(?i)((?<![A-Za-z])bearer\s+)[A-Za-z0-9._\-+/=]+")
_JWT_RE = re.compile(
    r"(?<![A-Za-z0-9_\-])eyJ[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+(?![A-Za-z0-9_\-])"
)
_SK_RE = re.compile(r"(?<![A-Za-z0-9_\-])sk-[A-Za-z0-9_\-]{8,}(?![A-Za-z0-9_\-])")
_PEM_RE = re.compile(r"-----BEGIN [A-Z ]*PRIVATE KEY-----.*?-----END [A-Z ]*PRIVATE KEY-----", re.DOTALL)
_AK_RE = re.compile(r"(?i)((?:access|secret)[-_]?key\s*[:=]\s*)[A-Za-z0-9_\-]{16,}")


def mask_secrets(text: str) -> str:
    """任何日志级别都必须执行的密钥/令牌脱敏。"""
    if not text:
        return text
    text = _PEM_RE.sub("[已脱敏私钥]", text)
    text = _JWT_RE.sub("***", text)
    text = _BEARER_RE.sub(r"\1***", text)
    text = _SK_RE.sub("sk-***", text)
    text = _AK_RE.sub(r"\1***", text)
    return text


def mask_pii(text: str) -> str:
    """个人信息掩码（INFO 及以上级别使用）。"""
    if not text:
        return text
    text = _ID_RE.sub(r"\1********\2", text)
    text = _PHONE_RE.sub(r"\1****\2", text)
    text = _LANDLINE_RE.sub(r"\1-***", text)
    text = _BANK_RE.sub(r"\1********\2", text)
    text = _LABELED_RE.sub(lambda m: f"{m.group(1)}：***", text)
    return text


def mask_log_text(text: str, *, pii: bool = True) -> str:
    """落盘日志脱敏：密钥总是脱敏；PII 在 INFO 及以上脱敏。"""
    if not text:
        return text
    text = mask_secrets(text)
    if pii:
        text = mask_pii(text)
    return text


class TraceIdFilter(logging.Filter):
    def filter(self, record: logging.LogRecord) -> bool:
        try:
            record.traceId = current_trace_id()
        except Exception:  # pragma: no cover - 防御
            record.traceId = "-"
        return True


class MaskingFilter(logging.Filter):
    def filter(self, record: logging.LogRecord) -> bool:
        try:
            message = record.getMessage()
            pii = record.levelno >= logging.INFO
            masked = mask_log_text(message, pii=pii)
            if masked != message:
                record.msg = masked
                record.args = ()
        except Exception:  # pragma: no cover - 日志脱敏为旁路行为
            pass
        return True


def setup_logging(level: int = logging.INFO) -> None:
    global _configured
    root = logging.getLogger()
    if _configured:
        root.setLevel(level)
        return
    root.setLevel(level)
    handler = logging.StreamHandler(stream=sys.stdout)
    handler.setFormatter(
        logging.Formatter("%(asctime)s %(levelname)s [%(name)s] [traceId=%(traceId)s] %(message)s")
    )
    handler.addFilter(TraceIdFilter())
    handler.addFilter(MaskingFilter())
    root.handlers[:] = [handler]
    logging.getLogger("uvicorn.access").setLevel(logging.WARNING)
    logging.getLogger("httpx").setLevel(logging.WARNING)
    _configured = True


def log_event(
    logger: logging.Logger,
    event: str,
    level: int = logging.INFO,
    **fields: object,
) -> None:
    """统一的事件行日志（`event key=value ...`，字段顺序即传入顺序）。"""
    parts = [event]
    for key, value in fields.items():
        if value is None:
            continue
        if isinstance(value, bool):
            value = "true" if value else "false"
        parts.append(f"{key}={value}")
    try:
        logger.log(level, " ".join(parts))
    except Exception:  # pragma: no cover - 日志为旁路行为
        pass
    try:
        with _event_lock:
            LOG_EVENT_COUNTS[event] += 1
            RECENT_EVENTS.append((time.time(), event))
    except Exception:  # pragma: no cover - 日志为旁路行为
        pass


def get_log_summary() -> dict[str, object]:
    """返回内存中的事件计数摘要（供只读演示工具 summarize_log 使用）。"""
    with _event_lock:
        counts = dict(LOG_EVENT_COUNTS.most_common(10))
        recent = list(RECENT_EVENTS)[-10:]
    return {"events": counts, "recent": [event for _, event in recent], "totalEvents": sum(LOG_EVENT_COUNTS.values())}
