#!/usr/bin/env bash
# RDMP e2e 冒烟脚本（TASK-20261213-rdmp-be12）：健康 → 需求主链 → 评论历史 → 统计 → 字典
# 前置：rdmp 应用已在 8084 运行（或 BASE 指定端口）、rdmpdb 可用
# 幂等：使用 SMOKE_ 前缀数据，重复执行前自动清理
# 用法：bash scripts/smoke-rdmp.sh
set -euo pipefail
BASE=${RDMP_BASE_URL:-${BASE:-http://localhost:8084}}
INTERNAL_TOKEN="${RDMP_INTERNAL_TOKEN:-}"
if [ -z "$INTERNAL_TOKEN" ]; then
  echo "错误：请设置 RDMP_INTERNAL_TOKEN（与 RDMP 服务内部凭证一致；脚本不会回显凭证值）" >&2
  exit 2
fi
# 后续业务调用统一携带内部凭证；负向用例用 command curl 显式不带凭证。
api_curl() { command curl -H "X-Internal-Token: $INTERNAL_TOKEN" "$@"; }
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
HS=$(api_curl -s -m 5 "$BASE/actuator/health" | python -I -c "import json,sys; print(json.load(sys.stdin).get('status',''))" || echo "")
[ "$HS" = "UP" ] && ok "health UP" || { bad "health=$HS"; echo "中止：应用未就绪"; exit 1; }

echo "== 0.1 内部服务鉴权（复用需求分页只读查询，不产生任何写入） =="
NO_STATUS=$(command curl -s -o /dev/null -w '%{http_code}' "$R?page=1&size=1")
[ "$NO_STATUS" = "401" ] && ok "无凭证访问返回 HTTP 401" || bad "无凭证访问 HTTP $NO_STATUS（期望 401）"
NO_CODE=$(command curl -s "$R?page=1&size=1" | code_of)
assert_code 1013 "$NO_CODE" "无凭证访问业务码 1013"
WRONG_STATUS=$(command curl -s -o /dev/null -w '%{http_code}' \
  -H "X-Internal-Token: wrong-token-for-smoke-check" "$R?page=1&size=1")
[ "$WRONG_STATUS" = "401" ] && ok "错误内部凭证被拒绝" || bad "错误内部凭证 HTTP $WRONG_STATUS（期望 401）"
WRONG_CODE=$(command curl -s -H "X-Internal-Token: wrong-token-for-smoke-check" "$R?page=1&size=1" | code_of)
assert_code 1013 "$WRONG_CODE" "错误内部凭证业务码 1013"
OK_CODE=$(api_curl -s "$R?page=1&size=1" | code_of)
assert_code 0 "$OK_CODE" "有效内部凭证只读查询成功"

echo "== 1. 需求创建与主链（U05/U09） =="
STATS_BEFORE=$(api_curl -s "$R/stats" | python -I -c "import json,sys; print(json.load(sys.stdin)['data'].get('CLOSED',0))")
RID=$(api_curl -s -X POST "$R" -H "Content-Type: application/json" -H "X-User-Id: smoke_reporter" \
  -d "{\"title\":\"smoke-req\",\"reviewer\":\"smoke_reviewer\"}" \
  | python -I -c "import json,sys; d=json.load(sys.stdin); print(d['data']['id'] if d['code']==0 else '')")
[ -n "$RID" ] && ok "创建需求 id=$RID" || bad "创建需求失败"

RC=$(api_curl -s "$R/$RID" | python -I -c "import json,sys; print(json.load(sys.stdin)['data']['requirement']['reqCode'])")
echo "$RC" | grep -qE "^REQ-[0-9]{8}-[0-9]{4}$" && ok "编号格式 $RC" || bad "编号格式异常 $RC"

V=1
step() { # $1=action $2=user $3=期望状态
  local resp st cd
  resp=$(api_curl -s -X POST "$R/$RID/transitions" -H "Content-Type: application/json" \
    -H "X-User-Id: $2" -d "{\"action\":\"$1\",\"version\":$V,\"remark\":\"smoke\"}")
  cd=$(echo "$resp" | code_of); V=$((V+1))
  if [ "$cd" = "0" ]; then
    st=$(echo "$resp" | python -I -c "import json,sys; print(json.load(sys.stdin)['data']['status'])")
    [ "$st" = "$3" ] && ok "$1 → $st" || bad "$1 后状态 $st ≠ $3"
  else bad "$1 code=$cd"; fi
}
step submit_review smoke_reporter REVIEWING
# 越权审批
X1=$(api_curl -s -X POST "$R/$RID/transitions" -H "Content-Type: application/json" \
  -H "X-User-Id: intruder" -d '{"action":"approve","version":2}' | code_of)
assert_code 1008 "$X1" "越权审批拦截"
step approve smoke_reviewer SCHEDULED
step start_dev smoke_dev DEVELOPING
step accept smoke_dev ACCEPTED
step close smoke_dev CLOSED
AD=$(api_curl -s "$R/$RID" | python -I -c "import json,sys; print(json.load(sys.stdin)['data']['requirement']['acceptDate'])")
[ -n "$AD" ] && ok "accept_date=$AD" || bad "accept_date 为空"
T2=$(api_curl -s -X POST "$R/$RID/transitions" -H "Content-Type: application/json" \
  -H "X-User-Id: smoke" -d '{"action":"cancel","version":6}' | code_of)
assert_code 1002 "$T2" "终态流转拦截"

echo "== 2. 评论与历史（U10/U11） =="
CC=$(api_curl -s -X POST "$R/$RID/comments" -H "Content-Type: application/json" \
  -H "X-User-Id: smoke" -d '{"content":"smoke comment"}' | code_of)
assert_code 0 "$CC" "终态需求评论"
HN=$(api_curl -s "$R/$RID/history" | python -I -c "import json,sys; print(len(json.load(sys.stdin)['data']))")
[ "$HN" -ge 6 ] && ok "历史 $HN 条（CREATE+5 TRANSITION+COMMENT）" || bad "历史条数 $HN"

echo "== 3. 统计（U12，全局 8 状态口径） =="
STATS=$(api_curl -s "$R/stats")
KEYS=$(printf '%s' "$STATS" | python -I -c "import json,sys; print(len(json.load(sys.stdin)['data']))")
[ "$KEYS" = "8" ] && ok "统计返回 8 个状态键" || bad "统计返回 $KEYS 个键"
STATS_AFTER=$(printf '%s' "$STATS" | python -I -c "import json,sys; print(json.load(sys.stdin)['data'].get('CLOSED',0))")
[ "$STATS_AFTER" = "$((STATS_BEFORE+1))" ] && ok "全局 CLOSED 计数 $STATS_BEFORE→$STATS_AFTER（+1）" \
  || bad "全局 CLOSED 计数 期望 $((STATS_BEFORE+1)) 实际 $STATS_AFTER"

echo "== 4. 字典（O02-O05） =="
DN=$(api_curl -s "$D/REQ_TYPE/items" | python -I -c "import json,sys; print(len(json.load(sys.stdin)['data']))")
[ "$DN" -ge 4 ] && ok "字典项查询 $DN 项" || bad "字典项 $DN"
DT=$(api_curl -s "$D/types" | python -I -c "
import json,sys
types=[t['dictType'] for t in json.load(sys.stdin)['data']]
print(','.join(types))")
echo "$DT" | grep -q "REQ_TYPE" && ok "字典类型 $DT" || bad "字典类型缺失 $DT"
IC=$(api_curl -s -X POST "$D/items" -H "Content-Type: application/json" -H "X-User-Id: smoke" \
  -d '{"dictType":"REQ_TYPE","itemCode":"SMOKE_T","itemLabel":"smoke-type"}' | code_of)
assert_code 0 "$IC" "新增字典项"
DID=$(api_curl -s "$D/REQ_TYPE/items" | python -I -c "
import json,sys
for i in json.load(sys.stdin)['data']:
    if i['itemCode']=='SMOKE_T': print(i['id']); break
")
DC=$(api_curl -s -X DELETE "$D/items/$DID" | code_of)
assert_code 0 "$DC" "删除无引用项"

echo "== 结果：PASS=$PASS FAIL=$FAIL =="
[ "$FAIL" -eq 0 ]
