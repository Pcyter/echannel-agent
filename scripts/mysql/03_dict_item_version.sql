-- ============================================================
-- RDMP 增量脚本 03：t_sys_dict_item 补 version 列（H04 乐观锁）
-- 背景：技术设计 §3.2 字典项表曾漏 version 列，H04 要求编辑乐观锁（决策日志 TASK-20261213-rdmp-be11）
-- 口径：01_schema.sql 已含该列；本脚本仅对旧库补列，幂等可重复执行（演示环境按 01→02→03 顺序建库不会报错）
-- 执行：mysql --default-character-set=utf8mb4 -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/03_dict_item_version.sql
-- ============================================================

SET @col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 't_sys_dict_item'
      AND COLUMN_NAME = 'version'
);

SET @ddl := IF(
    @col_exists = 0,
    'ALTER TABLE t_sys_dict_item ADD COLUMN version INT NOT NULL DEFAULT 1 COMMENT ''乐观锁（H04）'' AFTER status',
    'SELECT ''t_sys_dict_item.version 已存在，跳过'' AS msg'
);

PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
