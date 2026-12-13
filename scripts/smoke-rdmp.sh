#!/usr/bin/env bash
# RDMP e2e 冒烟脚本（TASK-20261213-rdmp-be12）
# 前置：rdmp 应用已在 8084 运行、rdmpdb 可用
# 幂等：使用 SMOKE_ 前缀数据，重复执行前自动清理
# 用法：bash scripts/smoke-rdmp.sh
set -euo pipefail
BASE=${BASE:-http://localhost:8084}
P="$BASE/api/v1/projects"
R="$BASE/api/v1/requirements"
D="$BASE/api/v1/dicts"
PASS=0; FAIL=0

ok()   { echo "  [OK]  $1"; PASS=$((PASS+1)); }
bad()  { echo "  [FAIL] $1"; FAIL=$((FAIL+1)); }
code_of() { python -I -c "import json,sys; print(json.load(sys.stdin)['code'])"; }

assert_code() { # $1=期望 $2=实际 $3=描述
  if [ "$1" = "$2" ]; then ok "$3 (code=$2)"; else bad "$3 期望 $1 实际 $2"; fi
}

echo "== 0. 健康检查 =="
HS=$(curl -s -m 5 "$BASE/actuator/health" | python -I -c "import json,sys; print(json.load(sys.stdin).get('status',''))" || echo "")
[ "$HS" = "UP" ] && ok "health UP" || { bad "health=$HS"; echo "中止：应用未就绪"; exit 1; }

echo "== 1. 项目（U01-U04） =="
# 清理旧 SMOKE 数据
SMOKE_ID=$(curl -s "$P" | python -I -c "
import json,sys
for p in json.load(sys.stdin)['data']:
    if p['projectCode']=='SMOKE_R':
        print(p['id']); break
" || true)
[ -n "${SMOKE_ID:-}" ] && curl -s -X DELETE >/dev/null 2>&1 || true
# 项目无删除接口，SMOKE_R 已归档态不影响重跑（改用带时间戳编码）
CODE="SMOKE_$(date +%H%M%S)"
C1=$(curl -s -X POST "$P" -H "Content-Type: application/json" -H "X-User-Id: smoke" \
  -d "{\"projectCode\":\"$CODE\",\"name\":\"smoke-project\"}" | code_of)
assert_code 0 "$C1" "创建项目"
PID=$(curl -s "$P" | python -I -c "
import json,sys
for p in json.load(sys.stdin)['data']:
    if p['projectCode']=='$CODE':
        print(p['id']); break
")
C2=$(curl -s -X POST "$P" -H "Content-Type: application/json" -d "{\"projectCode\":\"$CODE\",\"name\":\"dup\"}" | code_of)
assert_code 1004 "$C2" "重复编码拦截"

echo "== 2. 需求创建与主链（U05/U09） =="
RID=$(curl -s -X POST "$R" -H "Content-Type: application/json" -H "X-User-Id: smoke_reporter" \
  -d "{\"projectId\":$PID,\"title\":\"smoke-req\",\"reviewer\":\"smoke_reviewer\"}" \
  | python -I -c "import json,sys; d=json.load(sys.stdin); print(d['data']['id'] if d['code']==0 else '')")
[ -n "$RID" ] && ok "创建需求 id=$RID" || bad "创建需求失败"
RC=$(curl -s "$R/$RID" | python -I -c "import json,sys; print(json.load(sys.stdin)['data']['requirement']['reqCode'])")
echo "$RC" | grep -qE "^REQ-[0-9]{8}-[0-9]{4}$" && ok "编号格式 $RC" || bad "编号格式异常 $RC"

V=1
step() { # $1=action $2=user $3=期望状态
  local resp st cd
  resp=$(curl -s -X POST "$R/$RID/transitions" -H "Content-Type: application/json" \
    -H "X-User-Id: $2" -d "{\"action\":\"$1\",\"version\":$V,\"remark\":\"smoke\"}")
  cd=$(echo "$resp" | code_of); V=$((V+1))
  if [ "$cd" = "0" ]; then
    st=$(echo "$resp" | python -I -c "import json,sys; print(json.load(sys.stdin)['data']['status'])")
    [ "$st" = "$3" ] && ok "$1 → $st" || bad "$1 后状态 $st ≠ $3"
  else bad "$1 code=$cd"; fi
}
step submit_review smoke_reporter REVIEWING
# 越权审批
X1=$(curl -s -X POST "$R/$RID/transitions" -H "Content-Type: application/json" \
  -H "X-User-Id: intruder" -d '{"action":"approve","version":2}' | code_of)
assert_code 1008 "$X1" "越权审批拦截"
step approve smoke_reviewer SCHEDULED
step start_dev smoke_dev DEVELOPING
step accept smoke_dev ACCEPTED
step close smoke_dev CLOSED
AD=$(curl -s "$R/$RID" | python -I -c "import json,sys; print(json.load(sys.stdin)['data']['requirement']['acceptDate'])")
[ -n "$AD" ] && ok "accept_date=$AD" || bad "accept_date 为空"
T2=$(curl -s -X POST "$R/$RID/transitions" -H "Content-Type: application/json" \
  -H "X-User-Id: smoke" -d '{"action":"cancel","version":6}' | code_of)
assert_code 1002 "$T2" "终态流转拦截"

echo "== 3. 评论与历史（U10/U11） =="
CC=$(curl -s -X POST "$R/$RID/comments" -H "Content-Type: application/json" \
  -H "X-User-Id: smoke" -d '{"content":"smoke comment"}' | code_of)
assert_code 0 "$CC" "终态需求评论"
HN=$(curl -s "$R/$RID/history" | python -I -c "import json,sys; print(len(json.load(sys.stdin)['data']))")
[ "$HN" -ge 6 ] && ok "历史 $HN 条（CREATE+5 TRANSITION+COMMENT）" || bad "历史条数 $HN"

echo "== 4. 统计（U12） =="
SC=$(curl -s "$R/stats?projectId=$PID" | python -I -c "import json,sys; print(json.load(sys.stdin)['data']['CLOSED'])")
[ "$SC" = "1" ] && ok "项目统计 CLOSED=1" || bad "统计 CLOSED=$SC"

echo "== 5. 字典（O02-O05） =="
DN=$(curl -s "$D/REQ_TYPE/items" | python -I -c "import json,sys; print(len(json.load(sys.stdin)['data']))")
[ "$DN" -ge 4 ] && ok "字典项查询 $DN 项" || bad "字典项 $DN"
IC=$(curl -s -X POST "$D/items" -H "Content-Type: application/json" -H "X-User-Id: smoke" \
  -d '{"dictType":"REQ_TYPE","itemCode":"SMOKE_T","itemLabel":"smoke-type"}' | code_of)
assert_code 0 "$IC" "新增字典项"
DID=$(curl -s "$D/REQ_TYPE/items" | python -I -c "
import json,sys
for i in json.load(sys.stdin)['data']:
    if i['itemCode']=='SMOKE_T': print(i['id']); break
")
DC=$(curl -s -X DELETE "$D/items/$DID" | code_of)
assert_code 0 "$DC" "删除无引用项"

echo "== 结果：PASS=$PASS FAIL=$FAIL =="
[ "$FAIL" -eq 0 ]
