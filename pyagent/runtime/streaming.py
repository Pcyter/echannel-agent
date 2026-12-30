"""正文流式增量切块：沿可读边界切分，按序拼接严格等于原文。"""

from __future__ import annotations

import logging
from collections.abc import Callable

logger = logging.getLogger("pyagent.streaming")

MIN_CHARS = 6
MAX_CHARS = 24
_BREAKS = frozenset("。！？；，、,.!?;:\n\r ")


def split_answer_chunks(text: str, *, min_chars: int = MIN_CHARS, max_chars: int = MAX_CHARS) -> list[str]:
    """把已过滤的用户可见正文切为按序增量片段；空文本返回空列表。"""
    if not text:
        return []
    chunks: list[str] = []
    start = 0
    for index, char in enumerate(text):
        size = index + 1 - start
        if size >= max_chars or (size >= min_chars and char in _BREAKS):
            chunks.append(text[start : index + 1])
            start = index + 1
    if start < len(text):
        chunks.append(text[start:])
    return chunks


def emit_answer_chunks(text: str, on_answer: Callable[[str], None] | None) -> None:
    """旁路推送正文增量；回调异常不得影响本轮结果。"""
    if on_answer is None:
        return
    for delta in split_answer_chunks(text):
        try:
            on_answer(delta)
        except Exception as exc:  # noqa: BLE001 - 流式推送为旁路，不得影响本轮结果
            logger.debug("answer 增量回调失败 type=%s", type(exc).__name__)
