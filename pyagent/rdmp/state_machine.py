"""需求生命周期状态机（8 动作，表驱动）。"""

from __future__ import annotations

from dataclasses import dataclass

TERMINAL_STATUSES: frozenset[str] = frozenset({"CLOSED", "CANCELLED"})
REQ_STATUSES: tuple[str, ...] = (
    "DRAFT",
    "REVIEWING",
    "SCHEDULED",
    "DEVELOPING",
    "ACCEPTED",
    "CLOSED",
    "REJECTED",
    "CANCELLED",
)


@dataclass(frozen=True)
class Action:
    code: str
    from_statuses: frozenset[str]
    to_status: str
    reviewer_only: bool = False
    writes_accept_date: bool = False

    def allows_from(self, status: str) -> bool:
        if self.code == "cancel":
            return status not in TERMINAL_STATUSES
        return status in self.from_statuses


ACTIONS: dict[str, Action] = {
    "submit_review": Action("submit_review", frozenset({"DRAFT"}), "REVIEWING"),
    "approve": Action("approve", frozenset({"REVIEWING"}), "SCHEDULED", reviewer_only=True),
    "reject": Action("reject", frozenset({"REVIEWING"}), "REJECTED", reviewer_only=True),
    "rework": Action("rework", frozenset({"REJECTED"}), "DRAFT"),
    "start_dev": Action("start_dev", frozenset({"SCHEDULED"}), "DEVELOPING"),
    "accept": Action("accept", frozenset({"DEVELOPING"}), "ACCEPTED", writes_accept_date=True),
    "close": Action("close", frozenset({"ACCEPTED"}), "CLOSED"),
    "cancel": Action("cancel", frozenset(), "CANCELLED"),
}


def get_action(code: str | None) -> Action | None:
    if not code:
        return None
    return ACTIONS.get(str(code).strip().lower())


def is_terminal(status: str) -> bool:
    return status in TERMINAL_STATUSES
