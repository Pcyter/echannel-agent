"""出网/持久化方向 L1 敏感信息脱敏（手机号/身份证/银行卡/JWT/AK/内网 IP/邮箱/私钥/Bearer）。"""

from __future__ import annotations

import re
from typing import Any

_PEM_RE = re.compile(r"-----BEGIN [A-Z ]*PRIVATE KEY-----.*?-----END [A-Z ]*PRIVATE KEY-----", re.DOTALL)
_JWT_RE = re.compile(
    r"(?<![A-Za-z0-9_\-])eyJ[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+(?![A-Za-z0-9_\-])"
)
_BEARER_RE = re.compile(r"(?i)(?<![A-Za-z])(bearer)\s+[A-Za-z0-9._\-+/=]+")
_SK_RE = re.compile(r"(?<![A-Za-z0-9_\-])sk-[A-Za-z0-9_\-]{8,}(?![A-Za-z0-9_\-])")
_AK_RE = re.compile(
    r"(?i)(?<![A-Za-z0-9_])(ak|sk|access[_\-]?key|secret[_\-]?key|api[_\-]?key|auth[_\-]?token)\s*[:=]\s*([A-Za-z0-9_\-]{8,})"
)
_EMAIL_RE = re.compile(
    r"(?<![A-Za-z0-9._%+-])([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*@([A-Za-z0-9.-]+\.[A-Za-z]{2,})(?![A-Za-z0-9.-])"
)
_PRIVATE_IP_RE = re.compile(
    r"(?<![\d.])(?:10(?:\.\d{1,3}){3}|192\.168(?:\.\d{1,3}){2}|172\.(?:1[6-9]|2\d|3[01])(?:\.\d{1,3}){2})(?![\d.])"
)
_ID_RE = re.compile(r"(?<!\d)(\d{6})\d{8}(\d{3}[\dXx])(?![\dXx])")
_BANK_RE = re.compile(r"(?<!\d)(\d{4})\d{8,11}(\d{4})(?!\d)")
_PHONE_RE = re.compile(r"(?<!\d)(1[3-9]\d)\d{4}(\d{4})(?!\d)")


def _mask_private_ip(match: re.Match[str]) -> str:
    value = match.group(0)
    parts = value.split(".")
    if value.startswith("192.168.") and len(parts) == 4:
        return f"{parts[0]}.{parts[1]}.*.*"
    if value.startswith("172.") and len(parts) == 4:
        return f"{parts[0]}.{parts[1]}.*.*"
    return f"{parts[0]}.*.*.*"


def mask_text(text: str) -> str:
    if not text:
        return text
    value = _PEM_RE.sub("[已脱敏私钥]", text)
    value = _JWT_RE.sub("***", value)
    value = _BEARER_RE.sub(r"\1 ***", value)
    value = _SK_RE.sub("sk-***", value)
    value = _AK_RE.sub(lambda m: f"{m.group(1)}=***", value)
    value = _EMAIL_RE.sub(lambda m: f"{m.group(1)}***@{m.group(2)}", value)
    value = _PRIVATE_IP_RE.sub(_mask_private_ip, value)
    value = _ID_RE.sub(r"\1********\2", value)
    value = _BANK_RE.sub(r"\1********\2", value)
    value = _PHONE_RE.sub(r"\1****\2", value)
    return value


def mask_obj(value: Any) -> Any:
    """递归脱敏（dict / list / str）。"""
    if isinstance(value, str):
        return mask_text(value)
    if isinstance(value, list):
        return [mask_obj(item) for item in value]
    if isinstance(value, dict):
        return {key: mask_obj(item) for key, item in value.items()}
    return value
