"""初始化 rdmpdb（01→04 顺序执行 scripts/mysql；--reset 时先 DROP/CREATE 数据库）。

无需 mysql CLI；复用 pyagent.config 的 RDMP_DB_URL / RDMP_DB_USER / RDMP_DB_PASSWORD。
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from pyagent.config import Settings  # noqa: E402

SQL_FILES = (
    "01_schema.sql",
    "02_dict_init.sql",
    "03_dict_item_version.sql",
    "04_requirement_project_id_nullable.sql",
)


def split_statements(sql: str) -> list[str]:
    lines = []
    for line in sql.splitlines():
        if line.strip().startswith("--"):
            continue
        lines.append(line)
    text = "\n".join(lines)
    return [stmt.strip() for stmt in text.split(";") if stmt.strip()]


def main() -> int:
    parser = argparse.ArgumentParser(description="初始化 rdmpdb 数据库")
    parser.add_argument("--reset", action="store_true", help="先 DROP 再 CREATE 数据库")
    parser.add_argument(
        "--scripts-dir",
        default=str(Path(__file__).resolve().parent / "mysql"),
        help="SQL 脚本目录（默认 scripts/mysql）",
    )
    args = parser.parse_args()

    try:
        import pymysql
    except Exception as exc:  # pragma: no cover
        print(f"[init_db] 缺少 PyMySQL：{exc}", file=sys.stderr)
        return 2

    settings = Settings.from_env()
    host, port, database = settings.db_parts
    try:
        conn = pymysql.connect(
            host=host,
            port=port,
            user=settings.db_user,
            password=settings.db_password,
            charset="utf8mb4",
            autocommit=True,
        )
    except Exception as exc:
        print(f"[init_db] 连接 MySQL 失败 {host}:{port} -> {exc}", file=sys.stderr)
        return 1
    try:
        with conn.cursor() as cursor:
            if args.reset:
                cursor.execute(f"DROP DATABASE IF EXISTS `{database}`")
            cursor.execute(
                f"CREATE DATABASE IF NOT EXISTS `{database}` "
                "DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"
            )
            cursor.execute(f"USE `{database}`")
            for name in SQL_FILES:
                path = Path(args.scripts_dir) / name
                if not path.exists():
                    print(f"[init_db] 缺少脚本 {path}", file=sys.stderr)
                    return 1
                statements = split_statements(path.read_text(encoding="utf-8"))
                for statement in statements:
                    try:
                        cursor.execute(statement)
                    except Exception as exc:
                        print(f"[init_db] {name} 执行失败：{exc}\n{statement[:200]}", file=sys.stderr)
                        return 1
                print(f"[init_db] {name} OK ({len(statements)} statements)")
    finally:
        conn.close()
    print(f"[init_db] 数据库 `{database}` 就绪")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
