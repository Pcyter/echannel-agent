"""数据分级与安全守护（L1=PII→脱敏，L2=secret→整轮阻断；32KB 上限）。"""

from __future__ import annotations

import hashlib
import re
from dataclasses import dataclass

from pyagent.runtime.guard.masker import mask_text

SECRET_MESSAGE = "内容疑似包含密钥等敏感信息，已在出网前被拦截，不会外发或保存；请删除相关片段后重试。"
PAYLOAD_MESSAGE = "内容长度超过单次上限，请缩短输入或拆分后重试。"

# L2：密钥/凭据类模式（不含证件号）
_L2_PATTERNS: tuple[re.Pattern[str], ...] = (
    re.compile(r"-----BEGIN [A-Z ]*PRIVATE KEY-----", re.DOTALL),
    re.compile(
        r"(?<![A-Za-z0-9_\-])eyJ[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+(?![A-Za-z0-9_\-])"
    ),  # JWT
    re.compile(r"(?i)(?<![A-Za-z])bearer\s+[A-Za-z0-9._\-+/=]{8,}"),  # Bearer token
    re.compile(r"(?<![A-Za-z0-9_\-])sk-[A-Za-z0-9_\-]{8,}(?![A-Za-z0-9_\-])"),  # OpenAI-style secret key
    re.compile(
        r"(?i)(?<![A-Za-z0-9_])(?:ak|sk|access[_\-]?key|secret[_\-]?key|api[_\-]?key|auth[_\-]?token|password)"
        r"\s*[:=]\s*[A-Za-z0-9_\-+/=]{16,}"
    ),
    re.compile(r"(?i)(?<![A-Za-z0-9])(?:AKIA|ASIA)[0-9A-Z]{16}(?![0-9A-Z])"),  # AWS AK
)


@dataclass
class GuardOutcome:
    allowed: bool
    masked: str
    payload_bytes: int
    category: str | None = None  # "secret" | "payload_too_large" | None
    internal_reason: str | None = None
    user_message: str = ""
    payload_hash: str = ""


def contains_l2_secret(text: str) -> bool:
    if not text:
        return False
    return any(pattern.search(text) is not None for pattern in _L2_PATTERNS)


def payload_hash(text: str) -> str:
    return hashlib.sha256((text or "").encode("utf-8")).hexdigest()[:16]


def check_text(text: str, *, max_payload_bytes: int = 32768, default_class: str = "L1") -> GuardOutcome:
    raw = text or ""
    digest = payload_hash(raw)
    if (default_class or "L1").upper() == "L2":
        return GuardOutcome(
            allowed=False,
            masked="",
            payload_bytes=len(raw.encode("utf-8")),
            category="secret",
            internal_reason="guard.defaultClass=L2",
            user_message=SECRET_MESSAGE,
            payload_hash=digest,
        )
    if contains_l2_secret(raw):
        return GuardOutcome(
            allowed=False,
            masked="",
            payload_bytes=len(raw.encode("utf-8")),
            category="secret",
            internal_reason="L2 secret detected",
            user_message=SECRET_MESSAGE,
            payload_hash=digest,
        )
    masked = mask_text(raw)
    payload_bytes = len(masked.encode("utf-8"))
    if payload_bytes > max_payload_bytes:
        return GuardOutcome(
            allowed=False,
            masked="",
            payload_bytes=payload_bytes,
            category="payload_too_large",
            internal_reason="payload over max bytes",
            user_message=PAYLOAD_MESSAGE,
            payload_hash=digest,
        )
    return GuardOutcome(
        allowed=True,
        masked=masked,
        payload_bytes=payload_bytes,
        payload_hash=digest,
    )
