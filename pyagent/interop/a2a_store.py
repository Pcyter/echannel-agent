"""A2A 任务存储：working 仅内存，终态落盘 `./data/a2a-tasks/<taskId>.json`（TaskSnapshot）。"""

from __future__ import annotations

import json
import logging
import re
import threading
from pathlib import Path
from typing import Any

logger = logging.getLogger("pyagent.a2a.store")

TERMINAL_STATES = ("completed", "input-required", "failed", "auth-required")


def make_task(
    task_id: str,
    context_id: str,
    state: str,
    text: str,
    metadata: dict[str, Any] | None = None,
) -> dict[str, Any]:
    return {
        "kind": "task",
        "id": task_id,
        "contextId": context_id,
        "status": {
            "state": state,
            "message": {
                "role": "agent",
                "messageId": f"{task_id}-msg",
                "parts": [{"kind": "text", "text": text or ""}],
            },
        },
        "history": [],
        "metadata": metadata or {},
    }


def task_state(task: dict[str, Any] | None) -> str:
    if not isinstance(task, dict):
        return ""
    status = task.get("status")
    if isinstance(status, dict):
        return str(status.get("state") or "")
    return ""


def task_text(task: dict[str, Any] | None) -> str:
    if not isinstance(task, dict):
        return ""
    status = task.get("status")
    if not isinstance(status, dict):
        return ""
    message = status.get("message")
    if not isinstance(message, dict):
        return ""
    parts = message.get("parts") or []
    return "".join(str(part.get("text") or "") for part in parts if isinstance(part, dict))


class A2aTaskStore:
    def __init__(self, directory: str) -> None:
        self.directory = Path(directory or "./data/a2a-tasks")
        self._tasks: dict[str, dict[str, Any]] = {}
        self._lock = threading.Lock()

    def _file(self, task_id: str) -> Path:
        safe = re.sub(r"[^A-Za-z0-9._-]", "_", task_id or "task")[:120] or "task"
        return self.directory / f"{safe}.json"

    def _read_file(self, task_id: str) -> dict[str, Any] | None:
        path = self._file(task_id)
        if not path.exists():
            return None
        try:
            raw = json.loads(path.read_text(encoding="utf-8"))
        except Exception:
            return None
        if not isinstance(raw, dict):
            return None
        state = str(raw.get("state") or "")
        text = str(raw.get("text") or "")
        metadata = raw.get("metadata") if isinstance(raw.get("metadata"), dict) else {}
        context_id = str(raw.get("contextId") or raw.get("id") or task_id)
        return make_task(task_id, context_id, state, text, metadata)

    def find(self, task_id: str) -> dict[str, Any] | None:
        with self._lock:
            task = self._tasks.get(task_id)
        if task is not None:
            return task
        loaded = self._read_file(task_id)
        if loaded is not None:
            with self._lock:
                self._tasks[task_id] = loaded
        return loaded

    def find_completed(self, task_id: str) -> dict[str, Any] | None:
        task = self.find(task_id)
        if task is not None and task_state(task) in ("completed", "input-required"):
            return task
        return None

    def begin_task(self, task_id: str, working: dict[str, Any]) -> dict[str, Any] | None:
        """登记进行中任务；若已存在非 failed 任务则直接返回它（不重复执行）。"""
        with self._lock:
            existing = self._tasks.get(task_id)
            if existing is None:
                existing = self._read_file(task_id)
                if existing is not None:
                    self._tasks[task_id] = existing
            if existing is not None:
                state = task_state(existing)
                if state and state != "failed":
                    return existing
            self._tasks[task_id] = working
            return None

    def save(self, task: dict[str, Any]) -> None:
        task_id = str(task.get("id") or "")
        if not task_id:
            return
        with self._lock:
            self._tasks[task_id] = task
        if task_state(task) in TERMINAL_STATES:
            try:
                self.directory.mkdir(parents=True, exist_ok=True)
                snapshot = {
                    "id": task_id,
                    "contextId": task.get("contextId") or task_id,
                    "state": task_state(task),
                    "text": task_text(task),
                    "metadata": task.get("metadata") if isinstance(task.get("metadata"), dict) else {},
                }
                self._file(task_id).write_text(json.dumps(snapshot, ensure_ascii=False), encoding="utf-8")
            except Exception:
                logger.warning("A2A 任务落盘失败 taskId=%s", task_id)
