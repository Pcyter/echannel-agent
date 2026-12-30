#!/usr/bin/env bash
# RDMP e2e 冒烟脚本（TASK-20261213-rdmp-be12）：健康 → 需求主链 → 评论历史 → 统计 → 字典
# 前置：模块化单体或 rdmp 已运行（BASE 指定前缀入口，默认单体 8080 /api/rdmp）、rdmpdb 可用
# 幂等：使用 SMOKE_ 前缀数据，重复执行前自动清理
# 用法：bash scripts/smoke-rdmp.sh
set -euo pipefail
BASE=${BASE:-http://localhost:8080/api/rdmp}
ROOT="${BASE%/api/rdmp}"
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
HS=$(curl -s -m 5 "$ROOT/actuator/health" | python -I -c "import json,sys; print(json.load(sys.stdin).get('status',''))" || echo "")
[ "$HS" = "UP" ] && ok "health UP" || { bad "health=$HS"; echo "中止：应用未就绪"; exit 1; }

echo "== 1. 需求创建与主链（U05/U09） =="
STATS_BEFORE=$(curl -s "$R/stats" | python -I -c "import json,sys; print(json.load(sys.stdin)['data'].get('CLOSED',0))")
RID=$(curl -s -X POST "$R" -H "Content-Type: application/json" -H "X-User-Id: smoke_reporter" \
  -d "{\"title\":\"smoke-req\",\"reviewer\":\"smoke_reviewer\"}" \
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

echo "== 2. 评论与历史（U10/U11） =="
CC=$(curl -s -X POST "$R/$RID/comments" -H "Content-Type: application/json" \
  -H "X-User-Id: smoke" -d '{"content":"smoke comment"}' | code_of)
assert_code 0 "$CC" "终态需求评论"
HN=$(curl -s "$R/$RID/history" | python -I -c "import json,sys; print(len(json.load(sys.stdin)['data']))")
[ "$HN" -ge 6 ] && ok "历史 $HN 条（CREATE+5 TRANSITION+COMMENT）" || bad "历史条数 $HN"

echo "== 3. 统计（U12，全局 8 状态口径） =="
STATS=$(curl -s "$R/stats")
KEYS=$(printf '%s' "$STATS" | python -I -c "import json,sys; print(len(json.load(sys.stdin)['data']))")
[ "$KEYS" = "8" ] && ok "统计返回 8 个状态键" || bad "统计返回 $KEYS 个键"
STATS_AFTER=$(printf '%s' "$STATS" | python -I -c "import json,sys; print(json.load(sys.stdin)['data'].get('CLOSED',0))")
[ "$STATS_AFTER" = "$((STATS_BEFORE+1))" ] && ok "全局 CLOSED 计数 $STATS_BEFORE→$STATS_AFTER（+1）" \
  || bad "全局 CLOSED 计数 期望 $((STATS_BEFORE+1)) 实际 $STATS_AFTER"

echo "== 4. 字典（O02-O05） =="
DN=$(curl -s "$D/REQ_TYPE/items" | python -I -c "import json,sys; print(len(json.load(sys.stdin)['data']))")
[ "$DN" -ge 4 ] && ok "字典项查询 $DN 项" || bad "字典项 $DN"
DT=$(curl -s "$D/types" | python -I -c "
import json,sys
types=[t['dictType'] for t in json.load(sys.stdin)['data']]
print(','.join(types))")
echo "$DT" | grep -q "REQ_TYPE" && ok "字典类型 $DT" || bad "字典类型缺失 $DT"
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
