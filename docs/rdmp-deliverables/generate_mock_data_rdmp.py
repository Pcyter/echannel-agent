#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""RDMP 需求平台模拟数据生成器 + 一致性校验器。

按 docs/需求平台管理-功能需求文档（RDMP-FRD-001 V1.2）的 7 张表结构与 BR 规则造数，
用 Python 标准库 sqlite3 模拟落库并实跑校验（无需外部 DB 服务）；同时导出标准 SQL
INSERT 脚本（MySQL 8 / H2 MODE=MySQL 均可执行）与结果 JSON。

负载：100 用户 / 日均活跃 50 / 3 条流转路径各 30 条每天（共 90 条需求/天）/ 默认 7 天。

用法：
  python generate_mock_data_rdmp.py --users 100 --dau 50 --per-flow 30 --days 7 \
      --seed 20261212 --end-date 2026-12-12 --dir .
"""
import argparse
import json
import random
import sqlite3
from collections import Counter, defaultdict
from datetime import datetime, date, timedelta

# ------------------------- 业务常量（对齐 FRD） -------------------------
STATUSES = ["DRAFT", "REVIEWING", "SCHEDULED", "DEVELOPING",
            "ACCEPTED", "CLOSED", "REJECTED", "CANCELLED"]
REQ_TYPES = ["FEATURE", "OPTIMIZATION", "DEFECT", "TECH"]
PRIORITIES = ["P0", "P1", "P2", "P3"]
TYPE_WEIGHTS = [45, 25, 20, 10]          # 功能/优化/缺陷/技术 分布
PRIORITY_WEIGHTS = [10, 25, 50, 15]      # P0/P1/P2/P3 分布

# 流转路径：每步 (action, from_status, to_status, extra)
FLOW_NORMAL = [  # 正常闭环 5 次流转 → CLOSED
    ("submit_review", "DRAFT", "REVIEWING", None),
    ("approve", "REVIEWING", "SCHEDULED", None),
    ("start_dev", "SCHEDULED", "DEVELOPING", None),
    ("accept", "DEVELOPING", "ACCEPTED", "accept_date"),
    ("close", "ACCEPTED", "CLOSED", None),
]
FLOW_REWORK = [  # 打回重提 8 次流转 → CLOSED
    ("submit_review", "DRAFT", "REVIEWING", None),
    ("reject", "REVIEWING", "REJECTED", None),
    ("rework", "REJECTED", "DRAFT", None),
    ("submit_review", "DRAFT", "REVIEWING", None),
    ("approve", "REVIEWING", "SCHEDULED", None),
    ("start_dev", "SCHEDULED", "DEVELOPING", None),
    ("accept", "DEVELOPING", "ACCEPTED", "accept_date"),
    ("close", "ACCEPTED", "CLOSED", None),
]
FLOW_CANCEL = [  # 取消 2 次流转 → CANCELLED
    ("submit_review", "DRAFT", "REVIEWING", None),
    ("cancel", "REVIEWING", "CANCELLED", None),
]
FLOWS = {"normal": FLOW_NORMAL, "rework": FLOW_REWORK, "cancel": FLOW_CANCEL}

TITLE_TPL = [
    "{p}新增{p}能力", "{p}优化{p}交互体验", "修复{p}下的{p}异常",
    "{p}接入{p}配置", "{p}对接{p}接口", "{p}支持{p}批量处理",
]
DESC = "由模拟数据生成器创建，用于容量与一致性验证，无真实业务语义。"
COMMENT_TPL = ["已确认，按计划推进。", "这里需要再补充一下边界场景。", "联调通过，可以验收。",
               "优先级调整过，请留意。", "收到，今天处理。"]

# ------------------------- SQLite DDL（字段对齐 FRD 7 表） -------------------------
DDL = """
CREATE TABLE t_req_project (
  id INTEGER PRIMARY KEY AUTOINCREMENT, project_code TEXT NOT NULL UNIQUE,
  name TEXT NOT NULL, description TEXT, owner TEXT,
  status INTEGER NOT NULL DEFAULT 1, deleted INTEGER NOT NULL DEFAULT 0,
  created_at TEXT NOT NULL, updated_at TEXT NOT NULL);
CREATE TABLE t_req_requirement (
  id INTEGER PRIMARY KEY AUTOINCREMENT, req_code TEXT NOT NULL UNIQUE,
  project_id INTEGER NOT NULL, title TEXT NOT NULL, description TEXT,
  type TEXT NOT NULL DEFAULT 'FEATURE', priority TEXT NOT NULL DEFAULT 'P2',
  status TEXT NOT NULL DEFAULT 'DRAFT', owner TEXT, reporter TEXT, reviewer TEXT,
  expect_date TEXT, accept_date TEXT, version INTEGER NOT NULL DEFAULT 1,
  created_by TEXT, updated_by TEXT, deleted INTEGER NOT NULL DEFAULT 0,
  created_at TEXT NOT NULL, updated_at TEXT NOT NULL);
CREATE INDEX idx_project_status ON t_req_requirement(project_id, status);
CREATE INDEX idx_status ON t_req_requirement(status);
CREATE INDEX idx_priority ON t_req_requirement(priority);
CREATE TABLE t_req_comment (
  id INTEGER PRIMARY KEY AUTOINCREMENT, requirement_id INTEGER NOT NULL,
  content TEXT NOT NULL, author TEXT, deleted INTEGER NOT NULL DEFAULT 0,
  created_at TEXT NOT NULL);
CREATE INDEX idx_requirement_id ON t_req_comment(requirement_id);
CREATE TABLE t_req_history (
  id INTEGER PRIMARY KEY AUTOINCREMENT, requirement_id INTEGER NOT NULL,
  action TEXT NOT NULL, field TEXT, old_value TEXT, new_value TEXT,
  remark TEXT, operator TEXT, created_at TEXT NOT NULL);
CREATE INDEX idx_hist_requirement_id ON t_req_history(requirement_id);
CREATE TABLE t_req_code_seq (stat_date TEXT PRIMARY KEY, seq INTEGER NOT NULL DEFAULT 0);
CREATE TABLE t_sys_dict_type (
  id INTEGER PRIMARY KEY AUTOINCREMENT, dict_type TEXT NOT NULL UNIQUE,
  name TEXT NOT NULL, remark TEXT, status INTEGER NOT NULL DEFAULT 1,
  created_by TEXT, updated_by TEXT, created_at TEXT NOT NULL, updated_at TEXT NOT NULL);
CREATE TABLE t_sys_dict_item (
  id INTEGER PRIMARY KEY AUTOINCREMENT, dict_type TEXT NOT NULL, item_code TEXT NOT NULL,
  item_label TEXT NOT NULL, sort INTEGER NOT NULL DEFAULT 0, color TEXT,
  status INTEGER NOT NULL DEFAULT 1, remark TEXT, created_by TEXT, updated_by TEXT,
  created_at TEXT NOT NULL, updated_at TEXT NOT NULL,
  UNIQUE(dict_type, item_code));
"""

DICT_TYPES = [("REQ_TYPE", "需求类型"), ("REQ_PRIORITY", "优先级"),
              ("REQ_STATUS_LABEL", "状态展示"), ("PROJECT_STATUS", "项目状态")]
DICT_ITEMS = {
    "REQ_TYPE": [("FEATURE", "功能", 10), ("OPTIMIZATION", "优化", 20),
                 ("DEFECT", "缺陷", 30), ("TECH", "技术", 40)],
    "REQ_PRIORITY": [("P0", "紧急", 10), ("P1", "高", 20), ("P2", "中", 30), ("P3", "低", 40)],
    "REQ_STATUS_LABEL": [(s, s, (i + 1) * 10) for i, s in enumerate(STATUSES)],
    "PROJECT_STATUS": [("ENABLED", "启用", 10), ("ARCHIVED", "归档（冻结）", 20)],
}
PROJECTS = [("NXCH-ECH", "电渠平台"), ("NXCH-CH", "渠道集中化"), ("NXCH-AUTH", "统一认证"),
            ("NXCH-PAY", "支付中心"), ("NXCH-RDMP", "需求平台"), ("NXCH-GW", "前端网关"),
            ("NXCH-OPS", "运营支撑"), ("NXCH-DATA", "数据中台")]


def ts(d: date, minute_of_day: int, ms: int = 0) -> str:
    """把日期 + 日内分钟偏移转成 DATETIME(3) 文本。"""
    hh, mm = divmod(minute_of_day, 60)
    return "%s %02d:%02d:00.%03d" % (d.isoformat(), 8 + hh, mm, ms)


def sql_val(v):
    if v is None:
        return "NULL"
    if isinstance(v, str):
        return "'" + v.replace("\\", "\\\\").replace("'", "''") + "'"
    return str(v)


def main():
    ap = argparse.ArgumentParser(description="RDMP 模拟数据生成器 + 校验器")
    ap.add_argument("--users", type=int, default=100)
    ap.add_argument("--dau", type=int, default=50)
    ap.add_argument("--per-flow", type=int, default=30)
    ap.add_argument("--days", type=int, default=7)
    ap.add_argument("--seed", type=int, default=20261212)
    ap.add_argument("--end-date", default="2026-12-12")
    ap.add_argument("--dir", default=".")
    args = ap.parse_args()
    rnd = random.Random(args.seed)
    end_date = date.fromisoformat(args.end_date)
    dates = [end_date - timedelta(days=i) for i in range(args.days)][::-1]

    users = ["u%03d" % i for i in range(1, args.users + 1)]
    reviewers = ["rv%02d" % i for i in range(1, 6)]

    con = sqlite3.connect(":memory:")
    con.executescript(DDL)
    sql_buf = []  # 收集标准 SQL INSERT（MySQL/H2 兼容）
    counts = Counter()

    def ins(table, cols, values, sql_table=None):
        ph = ",".join("?" * len(cols))
        con.execute("INSERT INTO %s (%s) VALUES (%s)" % (table, ",".join(cols), ph), values)
        counts[table] += 1
        tgt = sql_table or table
        sql_buf.append("INSERT INTO %s (%s) VALUES (%s);" % (
            tgt, ",".join(cols), ",".join(sql_val(v) for v in values)))

    now0 = ts(dates[0], 0)
    # 字典类型 + 字典项
    for code, name in DICT_TYPES:
        ins("t_sys_dict_type", ["dict_type", "name", "remark", "status", "created_by",
                                "created_at", "updated_at"],
            [code, name, None, 1, "system", now0, now0])
    for dtype, items in DICT_ITEMS.items():
        for code, label, sort in items:
            color = None
            if dtype == "REQ_PRIORITY":
                color = {"P0": "danger", "P1": "warning"}.get(code, "info")
            elif dtype == "REQ_STATUS_LABEL":
                color = {"REJECTED": "danger", "ACCEPTED": "success", "CLOSED": "success"}.get(code, "info")
            ins("t_sys_dict_item", ["dict_type", "item_code", "item_label", "sort", "color",
                                    "status", "created_by", "created_at", "updated_at"],
                [dtype, code, label, sort, color, 1, "system", now0, now0])

    # 项目（含 1 个归档冻结项目，不挂需求）
    project_ids = {}
    for i, (code, name) in enumerate(PROJECTS):
        status = 0 if code == "NXCH-DATA" else 1
        cur = con.execute(
            "INSERT INTO t_req_project (project_code,name,description,owner,status,deleted,created_at,updated_at) "
            "VALUES (?,?,?,?,?,?,?,?)",
            (code, name, DESC, users[i % len(users)], status, 0, now0, now0))
        pid = cur.lastrowid
        project_ids[code] = pid
        counts["t_req_project"] += 1
        sql_buf.append("INSERT INTO t_req_project (id,project_code,name,description,owner,status,deleted,created_at,updated_at) VALUES (%s);"
                       % ",".join(sql_val(v) for v in [pid, code, name, DESC, users[i % len(users)], status, 0, now0, now0]))
    enabled_projects = [code for code, _ in PROJECTS if code != "NXCH-DATA"]

    # 需求 + 历史 + 评论 + 序列表（按天、按流程）
    seq_by_date = {}
    for d in dates:
        daily_active = sorted(rnd.sample(users, args.dau))
        day_seq = 0
        for flow_name, steps in FLOWS.items():
            for n in range(args.per_flow):
                day_seq += 1
                dstr = d.isoformat()
                req_code = "REQ-%s-%04d" % (dstr.replace("-", ""), day_seq)
                # 时间：当天 8:00 起按序号铺开，保证 created_at < 后续流转时间
                t0 = (n * 3 + list(FLOWS).index(flow_name)) % (9 * 60)
                created_at = ts(d, t0)
                rtype = rnd.choices(REQ_TYPES, TYPE_WEIGHTS)[0]
                prio = rnd.choices(PRIORITIES, PRIORITY_WEIGHTS)[0]
                reporter = rnd.choice(daily_active)
                owner = rnd.choice(daily_active)
                reviewer = rnd.choice([r for r in reviewers if r != reporter]) if rnd.random() < 0.8 else ""
                pcode = rnd.choice(enabled_projects)
                title = rnd.choice(TITLE_TPL).format(p=rnd.choice(["需求平台", "网关", "认证", "支付", "看板"]))
                expect_date = (d + timedelta(days=rnd.randint(3, 30))).isoformat()
                version = 1

                # 需求主表
                cur = con.execute(
                    "INSERT INTO t_req_requirement (req_code,project_id,title,description,type,priority,status,"
                    "owner,reporter,reviewer,expect_date,accept_date,version,created_by,updated_by,deleted,created_at,updated_at) "
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    (req_code, project_ids[pcode], title, DESC, rtype, prio, "DRAFT",
                     owner, reporter, reviewer, expect_date, None, version, reporter, owner, 0, created_at, created_at))
                rid = cur.lastrowid
                counts["t_req_requirement"] += 1
                sql_buf.append("INSERT INTO t_req_requirement (id,req_code,project_id,title,description,type,priority,status,owner,reporter,reviewer,expect_date,accept_date,version,created_by,updated_by,deleted,created_at,updated_at) VALUES (%s);"
                               % ",".join(sql_val(v) for v in [rid, req_code, project_ids[pcode], title, DESC, rtype, prio, "DRAFT",
                                                               owner, reporter, reviewer, expect_date, None, version, reporter, owner, 0, created_at, created_at]))

                # CREATE 历史
                ins("t_req_history", ["requirement_id", "action", "field", "old_value", "new_value",
                                      "remark", "operator", "created_at"],
                    [rid, "CREATE", None, None, None, "创建需求", reporter, created_at])

                cur_status = "DRAFT"
                accept_date = None
                step_min = t0
                for action, frm, to, extra in steps:
                    step_min += rnd.randint(1, 4)
                    step_ts = ts(d, min(step_min, 9 * 60), rnd.randint(0, 999))
                    version += 1
                    operator = reviewer if action in ("approve", "reject") and reviewer else rnd.choice(daily_active)
                    old_status = cur_status
                    cur_status = to
                    ins("t_req_history", ["requirement_id", "action", "field", "old_value", "new_value",
                                          "remark", "operator", "created_at"],
                        [rid, "TRANSITION", "status", old_status, to, action, operator, step_ts])
                    if extra == "accept_date":
                        accept_date = d.isoformat()

                # 回写终态 / version / accept_date / updated_at
                final_status = cur_status
                con.execute("UPDATE t_req_requirement SET status=?,version=?,accept_date=?,updated_at=? WHERE id=?",
                            (final_status, version, accept_date, step_ts, rid))
                # 同步修正导出的 INSERT：定位最后一条该需求主表语句
                main_sql_idx = None
                for k in range(len(sql_buf) - 1, -1, -1):
                    if sql_buf[k].startswith("INSERT INTO t_req_requirement (") and ("'%s'" % req_code) in sql_buf[k]:
                        main_sql_idx = k
                        break
                vals = [rid, req_code, project_ids[pcode], title, DESC, rtype, prio, final_status,
                        owner, reporter, reviewer, expect_date, accept_date, version, reporter, owner, 0, created_at, step_ts]
                sql_buf[main_sql_idx] = "INSERT INTO t_req_requirement (id,req_code,project_id,title,description,type,priority,status,owner,reporter,reviewer,expect_date,accept_date,version,created_by,updated_by,deleted,created_at,updated_at) VALUES (%s);" % ",".join(sql_val(v) for v in vals)

                # 评论：0~3 条，COMMENT 历史同步
                for _ in range(rnd.randint(0, 3)):
                    cmin = min(step_min + rnd.randint(1, 20), 9 * 60 + 55)
                    cts = ts(d, cmin, rnd.randint(0, 999))
                    author = rnd.choice(daily_active)
                    content = rnd.choice(COMMENT_TPL)
                    ins("t_req_comment", ["requirement_id", "content", "author", "deleted", "created_at"],
                        [rid, content, author, 0, cts])
                    ins("t_req_history", ["requirement_id", "action", "field", "old_value", "new_value",
                                          "remark", "operator", "created_at"],
                        [rid, "COMMENT", None, None, None, content[:60], author, cts])
        seq_by_date[dstr] = day_seq
        ins("t_req_code_seq", ["stat_date", "seq"], [dstr, day_seq])

    con.commit()

    # ---------------- 一致性校验 ----------------
    checks = []

    def ck(name, ok, detail):
        checks.append({"检查项": name, "结果": "PASS" if ok else "FAIL", "说明": detail})

    total_req = args.days * 3 * args.per_flow
    n_req = con.execute("SELECT COUNT(*) FROM t_req_requirement").fetchone()[0]
    ck("需求总量", n_req == total_req, "实际 %d / 期望 %d（%d 天 × 3 流程 × %d 条）" % (n_req, total_req, args.days, args.per_flow))

    bad_code = con.execute(
        "SELECT COUNT(*) FROM t_req_requirement WHERE req_code NOT GLOB 'REQ-????????-????'").fetchone()[0]
    ck("编号格式", bad_code == 0, "非法编号 %d 条" % bad_code)
    dup_code = con.execute("SELECT COUNT(*) FROM (SELECT req_code FROM t_req_requirement GROUP BY req_code HAVING COUNT(*)>1)").fetchone()[0]
    ck("编号唯一", dup_code == 0, "重复编号 %d 条" % dup_code)
    seq_ok = all(v == 3 * args.per_flow for v in seq_by_date.values())
    ck("编号跨天重置", seq_ok, "每日序号上限 %s" % seq_by_date)

    status_dist = dict(con.execute("SELECT status,COUNT(*) FROM t_req_requirement GROUP BY status").fetchall())
    expect_closed = args.days * 2 * args.per_flow  # normal + rework
    expect_cancel = args.days * args.per_flow
    ck("终态分布", status_dist.get("CLOSED", 0) == expect_closed and status_dist.get("CANCELLED", 0) == expect_cancel,
       "CLOSED=%d(期望%d) CANCELLED=%d(期望%d)" % (status_dist.get("CLOSED", 0), expect_closed, status_dist.get("CANCELLED", 0), expect_cancel))

    bad_enum = con.execute(
        "SELECT COUNT(*) FROM t_req_requirement WHERE type NOT IN ('FEATURE','OPTIMIZATION','DEFECT','TECH') "
        "OR priority NOT IN ('P0','P1','P2','P3') OR status NOT IN (%s)" %
        ",".join("'%s'" % s for s in STATUSES)).fetchone()[0]
    ck("枚举合法（字典 code）", bad_enum == 0, "越界枚举 %d 条" % bad_enum)

    no_create = con.execute(
        "SELECT COUNT(*) FROM t_req_requirement r WHERE NOT EXISTS "
        "(SELECT 1 FROM t_req_history h WHERE h.requirement_id=r.id AND h.action='CREATE')").fetchone()[0]
    ck("CREATE 历史齐全", no_create == 0, "缺 CREATE 历史的需求 %d 条" % no_create)

    ver_bad = con.execute(
        "SELECT COUNT(*) FROM t_req_requirement r WHERE r.version != "
        "(SELECT COUNT(*) FROM t_req_history h WHERE h.requirement_id=r.id AND h.action='TRANSITION') + 1").fetchone()[0]
    ck("version 与流转数一致", ver_bad == 0, "version 不匹配 %d 条（version = 流转数 + 1）" % ver_bad)

    self_approval = con.execute(
        "SELECT COUNT(*) FROM t_req_history h JOIN t_req_requirement r ON h.requirement_id=r.id "
        "WHERE h.action='TRANSITION' AND h.new_value IN ('SCHEDULED','REJECTED') "
        "AND r.reviewer!='' AND h.operator=r.reporter AND h.operator!=r.reviewer").fetchone()[0]
    ck("审批软约束（reviewer!=reporter）", self_approval == 0, "疑似自提自批 %d 条" % self_approval)

    accept_bad = con.execute(
        "SELECT COUNT(*) FROM t_req_requirement WHERE status IN ('ACCEPTED','CLOSED') AND accept_date IS NULL").fetchone()[0]
    ck("accept_date 落位", accept_bad == 0, "已验收/关闭但无验收日 %d 条" % accept_bad)

    orphan_c = con.execute("SELECT COUNT(*) FROM t_req_comment c LEFT JOIN t_req_requirement r ON c.requirement_id=r.id WHERE r.id IS NULL").fetchone()[0]
    orphan_h = con.execute("SELECT COUNT(*) FROM t_req_history h LEFT JOIN t_req_requirement r ON h.requirement_id=r.id WHERE r.id IS NULL").fetchone()[0]
    ck("无孤儿评论/历史", orphan_c == 0 and orphan_h == 0, "孤儿评论 %d / 孤儿历史 %d" % (orphan_c, orphan_h))

    frozen_req = con.execute(
        "SELECT COUNT(*) FROM t_req_requirement r JOIN t_req_project p ON r.project_id=p.id WHERE p.status=0").fetchone()[0]
    ck("冻结项目无需求", frozen_req == 0, "归档项目下需求 %d 条" % frozen_req)

    hist_rows = counts["t_req_history"]
    business_rows = counts["t_req_requirement"] + counts["t_req_comment"] + counts["t_req_project"] + counts["t_sys_dict_item"] + counts["t_sys_dict_type"]
    type_dist = dict(con.execute("SELECT type,COUNT(*) FROM t_req_requirement GROUP BY type").fetchall())
    prio_dist = dict(con.execute("SELECT priority,COUNT(*) FROM t_req_requirement GROUP BY priority").fetchall())
    active_per_day = args.dau

    all_pass = all(c["结果"] == "PASS" for c in checks)

    # ---------------- 落盘 ----------------
    import os
    outdir = os.path.abspath(args.dir)
    os.makedirs(outdir, exist_ok=True)
    db_path = os.path.join(outdir, "mock_rdmp.db")
    if os.path.exists(db_path):  # 保证重复执行幂等：只清理本脚本上次产出的库
        os.remove(db_path)
    disk = sqlite3.connect(db_path)
    disk.executescript(DDL)
    for tbl in ["t_sys_dict_type", "t_sys_dict_item", "t_req_project", "t_req_requirement",
                "t_req_comment", "t_req_history", "t_req_code_seq"]:
        rows = con.execute("SELECT * FROM %s" % tbl).fetchall()
        cols = [d[1] for d in con.execute("PRAGMA table_info(%s)" % tbl).fetchall()]
        disk.executemany("INSERT INTO %s (%s) VALUES (%s)" % (tbl, ",".join(cols), ",".join("?" * len(cols))), None) if False else None
        ph = ",".join("?" * len(cols))
        disk.executemany("INSERT INTO %s (%s) VALUES (%s)" % (tbl, ",".join(cols), ph), rows)
    disk.commit()
    disk.close()

    sql_path = os.path.join(outdir, "mock_rdmp_data.sql")
    with open(sql_path, "w", encoding="utf-8") as fh:
        fh.write("-- RDMP 模拟数据（标准 SQL INSERT，MySQL 8 / H2 MODE=MySQL 可执行）\n")
        fh.write("-- 负载：%d 用户 / 日均活跃 %d / 每流程 %d 条每天 / %d 天 / seed=%d\n\n" %
                 (args.users, args.dau, args.per_flow, args.days, args.seed))
        fh.write("\n".join(sql_buf) + "\n")

    result = {
        "负载假设": {"用户总数": args.users, "日均活跃": active_per_day, "流转流程数": len(FLOWS),
                 "每流程每日需求": args.per_flow, "每日需求合计": 3 * args.per_flow,
                 "模拟天数": args.days, "随机种子": args.seed,
                 "日期范围": "%s ~ %s" % (dates[0], dates[-1])},
        "落库行数": dict(counts),
        "状态分布": status_dist,
        "类型分布": type_dist,
        "优先级分布": prio_dist,
        "每日编号上限": seq_by_date,
        "容量推算": {
            "需求总数": n_req,
            "历史行数": hist_rows,
            "历史膨胀系数": round(hist_rows / business_rows, 2) if business_rows else 0,
            "业务表行数": business_rows,
            "DB 总行数": business_rows + hist_rows,
        },
        "校验": {"总数": len(checks), "通过": sum(1 for c in checks if c["结果"] == "PASS"),
                 "失败": sum(1 for c in checks if c["结果"] == "FAIL"), "明细": checks},
        "产物": {"SQLite 库": db_path, "SQL 脚本": sql_path},
    }
    json_path = os.path.join(outdir, "mock_rdmp_result.json")
    with open(json_path, "w", encoding="utf-8") as fh:
        json.dump(result, fh, ensure_ascii=False, indent=2)

    # ---------------- 控制台摘要 ----------------
    print("=" * 72)
    print("RDMP 模拟数据生成 + 校验  %s" % ("全绿 PASS" if all_pass else "存在 FAIL"))
    print("=" * 72)
    print("负载：%d 用户 / 日均活跃 %d / 每流程 %d 条/天 / %d 天" %
          (args.users, args.dau, args.per_flow, args.days))
    print("-" * 72)
    for c in checks:
        print("[%s] %-26s %s" % (c["结果"], c["检查项"], c["说明"]))
    print("-" * 72)
    print("需求 %d / 评论 %d / 历史 %d / 膨胀系数 %.2f" %
          (counts["t_req_requirement"], counts["t_req_comment"], hist_rows,
           hist_rows / business_rows if business_rows else 0))
    print("状态分布：%s" % status_dist)
    print("产物：%s" % db_path)
    print("      %s" % sql_path)
    print("      %s" % json_path)
    print("=" * 72)
    return 0 if all_pass else 1


if __name__ == "__main__":
    raise SystemExit(main())
