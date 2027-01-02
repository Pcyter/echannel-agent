#!/usr/bin/env bash
# 技能能力端到端冒烟（add-user-skills 任务 6.1）：
# 个人上传/列表/详情/启停/删除/同名 409、跨用户隔离、全局层 admin 维护
# （内部 token 通道）、fork 与停用联动、恶意包拒绝；对话匹配为尽力断言（不依赖 LLM 稳定输出）。
# 用法：AGENT_BASE=http://localhost:8081 SKILLS_INTERNAL_TOKEN=xxx ./scripts/e2e-skills.sh
set -euo pipefail

BASE="${AGENT_BASE:-http://localhost:8081}"
INTERNAL_TOKEN="${SKILLS_INTERNAL_TOKEN:-${RDMP_INTERNAL_TOKEN:-}}"
USER_A="${SKILLS_USER_A:-smoke-alice}"
USER_B="${SKILLS_USER_B:-smoke-bob}"
MARKER="SKILL_SMOKE_MARKER_OK"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

fail() { echo "FAIL: $1"; exit 1; }
section() { echo; echo "=== $1 ==="; }

skill_md="$TMP/skill.md"
cat > "$skill_md" <<EOF
---
name: smoke-skill
description: 冒烟测试技能（可安全删除）
version: 1.0.0
---
# 用法
当用户提到「技能冒烟」时输出 ${MARKER}。
EOF

global_md="$TMP/global.md"
cat > "$global_md" <<EOF
---
name: global-smoke
description: 全局层冒烟技能（可安全删除）
version: 1.0.0
---
# 用法
全体用户可用。
EOF

code_of() { curl -s -o "$1" -w "%{http_code}" "${@:2}"; }

section "1. health"
health=$(curl -sf "$BASE/actuator/health")
echo "$health" | grep -q '"status":"UP"' || fail "service not ready"

section "0. pre-clean leftovers from previous runs (idempotent)"
curl -s -X DELETE "$BASE/api/v1/skills/smoke-skill?confirm=true" -H "X-User-Id: $USER_A" > /dev/null || true
curl -s -X DELETE "$BASE/api/v1/skills/global-smoke?confirm=true" -H "X-User-Id: $USER_A" > /dev/null || true
if [ -n "$INTERNAL_TOKEN" ]; then
  curl -s -X DELETE "$BASE/api/v1/admin/skills/global-smoke?confirm=true" \
    -H "X-Internal-Token: $INTERNAL_TOKEN" -H "X-User-Id: ops-smoke" > /dev/null || true
fi

section "2. anonymous personal skills list -> 401/1013"
body="$TMP/anon.json"
code=$(code_of "$body" "$BASE/api/v1/skills")
grep -q '"code":1013' "$body" || fail "anonymous list expected code 1013, got: $(cat "$body")"
echo "anonymous list rejected: HTTP $code code=1013"

section "3. user A uploads personal skill"
body="$TMP/upload.json"
code=$(code_of "$body" -X POST "$BASE/api/v1/skills/uploads" \
  -H "X-User-Id: $USER_A" -F "file=@$skill_md;filename=skill.md" -F "overwrite=false")
grep -q '"code":0' "$body" || fail "upload failed (HTTP $code): $(cat "$body")"
grep -q '"name":"smoke-skill"' "$body" || fail "upload response missing name"
echo "upload ok: HTTP $code"

section "4. duplicate upload -> 409 with existing summary; overwrite=true succeeds"
body="$TMP/conflict.json"
code=$(code_of "$body" -X POST "$BASE/api/v1/skills/uploads" \
  -H "X-User-Id: $USER_A" -F "file=@$skill_md;filename=skill.md" -F "overwrite=false")
[ "$code" = "409" ] || fail "duplicate upload expected 409, got HTTP $code: $(cat "$body")"
echo "409 ok: $(cat "$body")"
body="$TMP/overwrite.json"
code=$(code_of "$body" -X POST "$BASE/api/v1/skills/uploads" \
  -H "X-User-Id: $USER_A" -F "file=@$skill_md;filename=skill.md" -F "overwrite=true")
grep -q '"overwritten":true' "$body" || fail "overwrite expected overwritten=true: $(cat "$body")"
echo "overwrite ok"

section "5. user A sees the skill (effective view); user B does not"
body="$TMP/list_a.json"
curl -sf "$BASE/api/v1/skills" -H "X-User-Id: $USER_A" > "$body"
grep -q '"name":"smoke-skill"' "$body" || fail "user A list missing smoke-skill"
body="$TMP/list_b.json"
curl -sf "$BASE/api/v1/skills" -H "X-User-Id: $USER_B" > "$body"
grep -q '"name":"smoke-skill"' "$body" && fail "user B must not see user A personal skill"
echo "personal scope isolation ok"

section "6. detail contains marker content, no absolute paths"
body="$TMP/detail.json"
curl -sf "$BASE/api/v1/skills/smoke-skill" -H "X-User-Id: $USER_A" > "$body"
grep -q "$MARKER" "$body" || fail "detail missing skill content"
grep -q 'user-skills' "$body" && fail "detail leaked server path"
echo "detail ok"

section "7. disable -> detail enabled=false; enable back"
body="$TMP/disable.json"
curl -sf -X POST "$BASE/api/v1/skills/smoke-skill/enabled" -H "X-User-Id: $USER_A" \
  -H 'Content-Type: application/json' -d '{"enabled":false}' > "$body"
grep -q '"code":0' "$body" || fail "disable failed: $(cat "$body")"
curl -sf "$BASE/api/v1/skills/smoke-skill" -H "X-User-Id: $USER_A" > "$body"
grep -q '"enabled":false' "$body" || fail "detail not disabled: $(cat "$body")"
curl -sf -X POST "$BASE/api/v1/skills/smoke-skill/enabled" -H "X-User-Id: $USER_A" \
  -H 'Content-Type: application/json' -d '{"enabled":true}' > "$body"
curl -sf "$BASE/api/v1/skills/smoke-skill" -H "X-User-Id: $USER_A" > "$body"
grep -q '"enabled":true' "$body" || fail "detail not enabled back: $(cat "$body")"
echo "disable/enable ok"

section "8. admin endpoint auth: anonymous 401, wrong bearer 401"
body="$TMP/admin_anon.json"
code=$(code_of "$body" "$BASE/api/v1/admin/skills")
grep -q '"code":1013' "$body" || fail "anonymous admin expected 1013: $(cat "$body")"
body="$TMP/admin_bad.json"
code=$(code_of "$body" "$BASE/api/v1/admin/skills" -H 'Authorization: Bearer wrong-token')
grep -q '"code":1013' "$body" || fail "bad bearer admin expected 1013: $(cat "$body")"
echo "admin gate ok"
body="$TMP/admin_ops.json"
code=$(code_of "$body" "$BASE/api/v1/admin/health/summary")
grep -q '"code":0' "$body" || fail "existing admin ops endpoint must stay open without Bearer (HTTP $code): $(cat "$body")"
echo "existing /admin/health/summary untouched: HTTP $code"

if [ -z "$INTERNAL_TOKEN" ]; then
  echo "SKILLS_INTERNAL_TOKEN not set: skip global-layer maintenance steps (9-12)"
else
  section "9. internal token uploads global skill"
  body="$TMP/gupload.json"
  code=$(code_of "$body" -X POST "$BASE/api/v1/admin/skills/uploads" \
    -H "X-Internal-Token: $INTERNAL_TOKEN" -H "X-User-Id: ops-smoke" \
    -F "file=@$global_md;filename=global.md" -F "overwrite=false")
  grep -q '"code":0' "$body" || fail "global upload failed (HTTP $code): $(cat "$body")"
  echo "global upload ok"

  section "10. both A and B match global skill; A forks personal copy"
  for u in "$USER_A" "$USER_B"; do
    body="$TMP/eff_$u.json"
    curl -sf "$BASE/api/v1/skills" -H "X-User-Id: $u" > "$body"
    grep -q '"name":"global-smoke"' "$body" || fail "user $u cannot see global-smoke"
  done
  body="$TMP/fork.json"
  code=$(code_of "$body" -X POST "$BASE/api/v1/skills/global-smoke/fork" -H "X-User-Id: $USER_A")
  grep -q '"code":0' "$body" || fail "fork failed (HTTP $code): $(cat "$body")"
  echo "global visibility + fork ok"

  section "11. admin disables global: A keeps personal fork, B no longer matches"
  body="$TMP/gdisable.json"
  curl -sf -X POST "$BASE/api/v1/admin/skills/global-smoke/enabled" \
    -H "X-Internal-Token: $INTERNAL_TOKEN" -H "X-User-Id: ops-smoke" \
    -H 'Content-Type: application/json' -d '{"enabled":false}' > "$body"
  body="$TMP/eff_a2.json"
  curl -sf "$BASE/api/v1/skills" -H "X-User-Id: $USER_A" > "$body"
  grep -q '"name":"global-smoke"' "$body" || fail "user A lost personal fork after global disable"
  body="$TMP/eff_b2.json"
  curl -sf "$BASE/api/v1/skills" -H "X-User-Id: $USER_B" > "$body"
  grep -q '"name":"global-smoke"' "$body" && fail "user B still matches disabled global skill"
  echo "global disable semantics ok"

  section "12. cleanup: delete fork + global skill (confirm=true)"
  curl -sf -X DELETE "$BASE/api/v1/skills/global-smoke?confirm=true" -H "X-User-Id: $USER_A" > /dev/null
  curl -sf -X DELETE "$BASE/api/v1/skills/smoke-skill?confirm=true" -H "X-User-Id: $USER_A" > /dev/null
  body="$TMP/gdel.json"
  code=$(code_of "$body" -X DELETE "$BASE/api/v1/admin/skills/global-smoke?confirm=true" \
    -H "X-Internal-Token: $INTERNAL_TOKEN" -H "X-User-Id: ops-smoke")
  grep -q '"code":0' "$body" || fail "global delete failed: $(cat "$body")"
  echo "cleanup ok"
fi

section "13. malicious zip (path traversal) rejected with 4xx"
if python3 -c 'import zipfile' >/dev/null 2>&1; then
  python3 - "$TMP/evil.zip" <<'PY'
import zipfile, sys
with zipfile.ZipFile(sys.argv[1], 'w') as z:
    z.writestr('../evil.md', 'x')
PY
  body="$TMP/evil.json"
  code=$(code_of "$body" -X POST "$BASE/api/v1/skills/uploads" \
    -H "X-User-Id: $USER_A" -F "file=@$TMP/evil.zip;filename=evil.zip")
  [ "$code" -ge 400 ] && [ "$code" -lt 500 ] || fail "evil zip expected 4xx, got HTTP $code"
  echo "evil zip rejected: HTTP $code"
else
  echo "python3 not available: skip malicious zip case (covered by SkillPackageValidatorTest)"
fi

section "14. chat best-effort: skill body loaded (warn-only, LLM dependent)"
if command -v curl >/dev/null 2>&1; then
  body="$TMP/chat.json"
  code=$(code_of "$body" -X POST "$BASE/api/v1/skills/uploads" \
    -H "X-User-Id: $USER_A" -F "file=@$skill_md;filename=skill.md" -F "overwrite=true") || true
  chat=$(curl -sf -X POST "$BASE/api/v1/chat" \
    -H 'Content-Type: application/json' -H "X-User-Id: $USER_A" \
    -d "{\"sessionId\":\"smoke-skill-chat\",\"input\":\"请介绍技能冒烟\"}") || chat=''
  if printf '%s' "$chat" | grep -q "$MARKER"; then
    echo "chat matched skill marker"
  else
    echo "WARN: chat did not emit marker (LLM behavior varies); verify via user_skill_query/list in conversation"
  fi
  curl -sf -X DELETE "$BASE/api/v1/skills/smoke-skill?confirm=true" -H "X-User-Id: $USER_A" > /dev/null || true
fi

echo
echo "skills smoke passed"
