-- ============================================================
-- RDMP 增量脚本 04：t_req_requirement.project_id 改可空 + 下线 PROJECT_STATUS 字典
-- 背景：项目管理能力下线，需求创建不再携带项目标识（OpenSpec change
--       remove-project-management，任务 1.1/1.3）。应用不再写入该列，
--       新建需求的 project_id 为 NULL；项目状态字典类型与字典项一并清理。
-- 口径：01_schema.sql 已含该列且已是可空定义；02_dict_init.sql 已不再初始化
--       PROJECT_STATUS；本脚本仅对旧库改列并清理存量字典，幂等可重复执行
--       （演示环境按 01→02→03→04 顺序建库不会报错）。
-- 数据：不删除项目表、不删除历史需求数据，历史需求的 project_id 保持原值。
-- 执行：mysql --default-character-set=utf8mb4 -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/04_requirement_project_id_nullable.sql
-- ============================================================

-- 判定 project_id 是否需要调整：列不可空，或注释仍是旧的「所属项目」
SET @col_nullable := (
    SELECT IS_NULLABLE
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 't_req_requirement'
      AND COLUMN_NAME = 'project_id'
);

SET @col_comment := (
    SELECT COLUMN_COMMENT
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 't_req_requirement'
      AND COLUMN_NAME = 'project_id'
);

SET @ddl := IF(
    @col_nullable = 'YES' AND @col_comment = '历史遗留列，应用不再写入',
    'SELECT ''t_req_requirement.project_id 已可空且注释已更新，跳过'' AS msg',
    'ALTER TABLE t_req_requirement MODIFY COLUMN project_id BIGINT UNSIGNED NULL DEFAULT NULL COMMENT ''历史遗留列，应用不再写入'''
);

PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 幂等下线 PROJECT_STATUS 字典：先子项、后类型（目标表无外键，顺序仅为可读性）
DELETE FROM t_sys_dict_item WHERE dict_type = 'PROJECT_STATUS';
DELETE FROM t_sys_dict_type WHERE dict_type = 'PROJECT_STATUS';
