"""每日需求编号生成器（REQ-YYYYMMDD-NNNN，Asia/Shanghai）。

与 Java 版一致：`UPDATE t_req_code_seq SET seq = LAST_INSERT_ID(seq + 1) WHERE stat_date = ?`，
0 行时 `INSERT IGNORE` 补行后再执行；同一连接 `SELECT LAST_INSERT_ID()` 取号。
MySQL 不支持 `UPDATE ... RETURNING`，因此不使用 RETURNING。
"""

from __future__ import annotations

from datetime import date, datetime, timedelta, timezone
from zoneinfo import ZoneInfo

from sqlalchemy import text

try:
    SHANGHAI = ZoneInfo("Asia/Shanghai")
except Exception:  # Windows 缺少 tzdata 时回退到 UTC+8（与 Asia/Shanghai 无夏令时等价）
    SHANGHAI = timezone(timedelta(hours=8), "Asia/Shanghai")
_UPDATE_SQL = text("UPDATE t_req_code_seq SET seq = LAST_INSERT_ID(seq + 1) WHERE stat_date = :d")
_INSERT_SQL = text("INSERT IGNORE INTO t_req_code_seq (stat_date, seq) VALUES (:d, 0)")
_SELECT_SQL = text("SELECT LAST_INSERT_ID()")


def today_shanghai() -> date:
    return datetime.now(SHANGHAI).date()


def next_seq(session, day: date) -> int:
    result = session.execute(_UPDATE_SQL, {"d": day})
    if result.rowcount == 0:
        session.execute(_INSERT_SQL, {"d": day})
        result = session.execute(_UPDATE_SQL, {"d": day})
        if result.rowcount == 0:
            raise RuntimeError(f"编号序列取号失败: {day}")
    seq = session.execute(_SELECT_SQL).scalar()
    if seq is None:
        raise RuntimeError("LAST_INSERT_ID 读取失败")
    return int(seq)


def next_req_code(session, day: date | None = None) -> str:
    current = day or today_shanghai()
    seq = next_seq(session, current)
    return f"REQ-{current.strftime('%Y%m%d')}-{seq:04d}"
