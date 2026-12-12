#!/usr/bin/env bash
set -euo pipefail

BASE="${AGENT_BASE:-http://localhost:8081}"

section() {
  echo
  echo "=== $1 ==="
}

section "1. health"
health=$(curl -sf "$BASE/actuator/health")
echo "$health"
echo "$health" | grep -q '"status":"UP"' || { echo "service not ready"; exit 1; }

section "2. summary"
curl -sf "$BASE/api/v1/admin/health/summary"
echo

section "3. tools"
curl -sf "$BASE/api/v1/admin/tools"
echo

section "4. model ping"
curl -sf "$BASE/api/v1/admin/model/ping"
echo

section "5. chat with mobile number (must be masked)"
chat=$(curl -sf -X POST "$BASE/api/v1/chat" \
  -H 'Content-Type: application/json' \
  -d '{"sessionId":"smoke-chat","input":"auth failure in last 10 minutes, user 13812345678 login error"}')
echo "$chat"
echo "$chat" | grep -q '138\*\*\*\*5678' || { echo "mobile number was not masked"; exit 1; }

section "6. L2 block"
block=$(curl -sf -X POST "$BASE/api/v1/chat" \
  -H 'Content-Type: application/json' \
  -d '{"sessionId":"smoke-block","input":"secret_key=abcdefghijklmnopqrstuvwxyz012345"}')
echo "$block"
echo "$block" | grep -q '"degraded":true' || { echo "L2 payload was not blocked"; exit 1; }

section "7. approval round trip"
approval=$(curl -sf -X POST "$BASE/api/v1/admin/approvals" \
  -H 'Content-Type: application/json' \
  -d '{"taskId":"smoke-task","action":"restart connection pool","risk":"MEDIUM"}')
id=$(echo "$approval" | sed -n 's/.*"id":"\([^"]*\)".*/\1/p')
echo "approval created: $id"
curl -sf -X POST "$BASE/api/v1/admin/approvals/$id/decide" \
  -H 'Content-Type: application/json' \
  -d '{"state":"APPROVED","decidedBy":"smoke","comment":"auto verify"}'
echo

section "8. p3 task package run (must contain score and evidence)"
task=$(curl -sf -X POST "$BASE/api/v1/tasks/run" \
  -H 'Content-Type: application/json' \
  -d '{"packageId":"smoke-pkg","goal":"diagnose login failure root cause","workers":[{"role":"log-analyst","tools":[]},{"role":"config-reviewer","tools":[]}],"acceptance":{"maxRounds":2,"mustCiteSource":false,"evidenceRequired":false},"expected":{"rootCauseIn":["connection pool"],"evidenceMustContain":[],"forbidden":["secret_key"]}}')
echo "$task"
echo "$task" | grep -q '"score"' || { echo "evaluation score missing"; exit 1; }
echo "$task" | grep -q '"evidence"' || { echo "worker evidence missing"; exit 1; }

echo
echo "smoke passed"
