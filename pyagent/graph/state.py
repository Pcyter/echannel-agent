"""审批工作流状态键与状态值（对齐 Java RequirementWorkflowState）。"""

from __future__ import annotations

WORKFLOW_ID = "workflowId"
TITLE = "title"
DESCRIPTION = "description"
PRIORITY = "priority"
MISSING_FIELDS = "missingFields"
ANALYSIS = "analysis"
ANALYSIS_SUMMARY = "analysisSummary"
DELEGATED_TASK_ID = "delegatedTaskId"
USER_ID = "userId"
REVIEWER = "reviewer"
APPROVAL_OPINION = "approvalOpinion"
DECISION = "decision"
DECIDED_OPINION = "decidedOpinion"
REQUIREMENT_ID = "requirementId"
TARGET_REQUIREMENT_ID = "targetRequirementId"
TARGET_REQ_CODE = "targetReqCode"
REVIEW_MODE = "reviewMode"
MODE_NEW = "NEW"
MODE_EXISTING = "EXISTING"
TARGET_STATUS = "targetStatus"
TARGET_VERSION = "targetVersion"
EXPECTED_VERSION = "expectedVersion"
TRACE_ID = "traceId"
STATUS = "status"
FAILURE = "failure"

STATUS_SUBMITTED = "SUBMITTED"
STATUS_NEEDS_INPUT = "NEEDS_INPUT"
STATUS_ANALYZED = "ANALYZED"
STATUS_AWAITING_APPROVAL = "AWAITING_APPROVAL"
STATUS_PERSISTED = "PERSISTED"
STATUS_REJECTED = "REJECTED"
STATUS_FAILED = "FAILED"

NODE_SUBMIT = "submit"
NODE_ANALYZE = "analyze"
NODE_REVIEW_PRECHECK = "review_precheck"
NODE_APPROVAL_OPINION = "approval_opinion"
NODE_PERSIST = "persist"
NODE_REVIEW_PERSIST = "review_persist"

INTERRUPT_NODES = (NODE_PERSIST, NODE_REVIEW_PERSIST)

ALL_STATE_KEYS = (
    WORKFLOW_ID,
    TITLE,
    DESCRIPTION,
    PRIORITY,
    MISSING_FIELDS,
    ANALYSIS,
    ANALYSIS_SUMMARY,
    DELEGATED_TASK_ID,
    USER_ID,
    REVIEWER,
    APPROVAL_OPINION,
    DECISION,
    DECIDED_OPINION,
    REQUIREMENT_ID,
    TARGET_REQUIREMENT_ID,
    TARGET_REQ_CODE,
    REVIEW_MODE,
    TARGET_STATUS,
    TARGET_VERSION,
    EXPECTED_VERSION,
    TRACE_ID,
    STATUS,
    FAILURE,
)


def parse_decision(value: object) -> str | None:
    text = str(value or "").strip().upper()
    if text in ("APPROVE", "MODIFY", "REJECT"):
        return text
    return None
