-- ============================================================
-- RDMP 增量脚本 03：t_sys_dict_item 补 version 列（H04 乐观锁）
-- 背景：技术设计 §3.2 字典项表漏 version 列，H04 要求编辑乐观锁（决策日志 TASK-20261213-rdmp-be11）
-- 幂等：已存在该列时会报 Duplicate column，可忽略（或先查 information_schema）
-- 执行：mysql --default-character-set=utf8mb4 -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/03_dict_item_version.sql
-- ============================================================
ALTER TABLE t_sys_dict_item
    ADD COLUMN version INT NOT NULL DEFAULT 1 COMMENT '乐观锁（H04）' AFTER status;
