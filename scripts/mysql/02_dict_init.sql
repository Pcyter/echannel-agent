-- ============================================================
-- RDMP 需求平台管理 · 字典初始化（BE-02）
-- 依据：技术设计 §3.2 / 需求梳理 §5.4（四类字典）
-- 口径：INSERT IGNORE 幂等；code 稳定不可改；color 用 Element Plus 语义色
-- 执行：mysql -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/02_dict_init.sql
-- ============================================================

-- 字典类型（4 类）
INSERT IGNORE INTO t_sys_dict_type (dict_type, name, remark, status, created_by) VALUES
('REQ_TYPE',          '需求类型',   NULL, 1, 'system'),
('REQ_PRIORITY',      '需求优先级', NULL, 1, 'system'),
('REQ_STATUS_LABEL',  '需求状态',   '仅管展示文案与颜色，不改状态机流转逻辑', 1, 'system'),
('PROJECT_STATUS',    '项目状态',   NULL, 1, 'system');

-- REQ_TYPE 需求类型（4 项）
INSERT IGNORE INTO t_sys_dict_item (dict_type, item_code, item_label, sort, color, status, created_by) VALUES
('REQ_TYPE', 'FEATURE',      '功能', 1, 'primary', 1, 'system'),
('REQ_TYPE', 'OPTIMIZATION', '优化', 2, 'success', 1, 'system'),
('REQ_TYPE', 'DEFECT',       '缺陷', 3, 'danger',  1, 'system'),
('REQ_TYPE', 'TECH',         '技术', 4, 'info',    1, 'system');

-- REQ_PRIORITY 需求优先级（4 项，默认 P2）
INSERT IGNORE INTO t_sys_dict_item (dict_type, item_code, item_label, sort, color, status, created_by) VALUES
('REQ_PRIORITY', 'P0', 'P0 紧急', 1, 'danger',  1, 'system'),
('REQ_PRIORITY', 'P1', 'P1 高',   2, 'warning', 1, 'system'),
('REQ_PRIORITY', 'P2', 'P2 中',   3, 'primary', 1, 'system'),
('REQ_PRIORITY', 'P3', 'P3 低',   4, 'info',    1, 'system');

-- REQ_STATUS_LABEL 需求状态（8 项；CLOSED 即业务语义"已关闭（归档）"）
INSERT IGNORE INTO t_sys_dict_item (dict_type, item_code, item_label, sort, color, status, created_by) VALUES
('REQ_STATUS_LABEL', 'DRAFT',      '草稿',          1, 'info',    1, 'system'),
('REQ_STATUS_LABEL', 'REVIEWING',  '评审中',        2, 'warning', 1, 'system'),
('REQ_STATUS_LABEL', 'SCHEDULED',  '已排期',        3, 'primary', 1, 'system'),
('REQ_STATUS_LABEL', 'DEVELOPING', '开发中',        4, 'primary', 1, 'system'),
('REQ_STATUS_LABEL', 'ACCEPTED',   '已验收',        5, 'success', 1, 'system'),
('REQ_STATUS_LABEL', 'CLOSED',     '已关闭（归档）', 6, 'success', 1, 'system'),
('REQ_STATUS_LABEL', 'REJECTED',   '已打回',        7, 'danger',  1, 'system'),
('REQ_STATUS_LABEL', 'CANCELLED',  '已取消',        8, 'info',    1, 'system');

-- PROJECT_STATUS 项目状态（2 项；0 为"归档（冻结）"，与需求 CLOSED 严格区分）
INSERT IGNORE INTO t_sys_dict_item (dict_type, item_code, item_label, sort, color, status, created_by) VALUES
('PROJECT_STATUS', '1', '启用',          1, 'success', 1, 'system'),
('PROJECT_STATUS', '0', '已冻结（归档）', 2, 'info',    1, 'system');
