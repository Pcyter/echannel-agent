-- ============================================================
-- RDMP 需求平台管理 · 建表脚本（BE-02）
-- 依据：docs/rdmp-deliverables/3.需求平台管理_技术设计文档.md §3.2
-- 口径：MySQL 8 / utf8mb4 / 时间 DATETIME(3) / 幂等可重复执行
-- 执行：mysql -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/01_schema.sql
-- ============================================================

-- 1. 项目表
CREATE TABLE IF NOT EXISTS t_req_project (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    project_code VARCHAR(32)    NOT NULL COMMENT '项目编码（大写/数字/中划线，业务稳定标识）',
    name        VARCHAR(128)    NOT NULL COMMENT '项目名称',
    description VARCHAR(512)    NULL COMMENT '描述',
    owner       VARCHAR(64)     NULL COMMENT '负责人',
    status      TINYINT         NOT NULL DEFAULT 1 COMMENT '1 启用 / 0 归档（冻结）',
    deleted     TINYINT         NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_project_code (project_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'RDMP 项目表';

-- 2. 需求表
CREATE TABLE IF NOT EXISTS t_req_requirement (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    req_code    VARCHAR(32)     NOT NULL COMMENT '编号 REQ-YYYYMMDD-XXXX（当日自增）',
    project_id  BIGINT UNSIGNED NULL COMMENT '历史遗留列，应用不再写入（项目管理已下线）',
    title       VARCHAR(200)    NOT NULL COMMENT '标题',
    description TEXT            NULL COMMENT '描述',
    type        VARCHAR(32)     NOT NULL DEFAULT 'FEATURE' COMMENT '类型字典 item_code',
    priority    VARCHAR(16)     NOT NULL DEFAULT 'P2' COMMENT '优先级字典 item_code',
    status      VARCHAR(16)     NOT NULL DEFAULT 'DRAFT' COMMENT '状态枚举',
    owner       VARCHAR(64)     NULL COMMENT '负责人',
    reporter    VARCHAR(64)     NULL COMMENT '提出人',
    reviewer    VARCHAR(64)     NULL COMMENT '审批人（C05 软约束）',
    expect_date DATE            NULL COMMENT '期望完成日',
    accept_date DATE            NULL COMMENT '验收日（accept 动作写入）',
    version     INT             NOT NULL DEFAULT 1 COMMENT '乐观锁',
    created_by  VARCHAR(64)     NULL COMMENT '创建人',
    updated_by  VARCHAR(64)     NULL COMMENT '更新人',
    deleted     TINYINT         NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_req_code (req_code),
    KEY idx_project_status (project_id, status),
    KEY idx_status (status),
    KEY idx_priority (priority)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'RDMP 需求表';

-- 3. 评论表
CREATE TABLE IF NOT EXISTS t_req_comment (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    requirement_id BIGINT UNSIGNED NOT NULL COMMENT '需求 ID',
    content        VARCHAR(2000)   NOT NULL COMMENT '评论内容（BR-10 不脱敏）',
    author         VARCHAR(64)     NULL COMMENT '作者（X-User-Id）',
    deleted        TINYINT         NOT NULL DEFAULT 0 COMMENT '逻辑删除（D03 P2）',
    created_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_requirement_id (requirement_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'RDMP 评论表';

-- 4. 变更历史表（追加型：无 deleted、永不更新）
CREATE TABLE IF NOT EXISTS t_req_history (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    requirement_id BIGINT UNSIGNED NOT NULL COMMENT '需求 ID',
    action         VARCHAR(16)     NOT NULL COMMENT 'CREATE/UPDATE/TRANSITION/COMMENT',
    field          VARCHAR(32)     NULL COMMENT '变更字段（流转为 status）',
    old_value      VARCHAR(512)    NULL COMMENT '旧值（枚举存 item_code）',
    new_value      VARCHAR(512)    NULL COMMENT '新值（枚举存 item_code）',
    remark         VARCHAR(512)    NULL COMMENT '流转备注',
    operator       VARCHAR(64)     NULL COMMENT '操作人',
    created_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_requirement_id (requirement_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'RDMP 变更历史表（追加型）';

-- 5. 编号序列表（当日自增，主键即日期）
CREATE TABLE IF NOT EXISTS t_req_code_seq (
    stat_date DATE          NOT NULL COMMENT '日期（Asia/Shanghai）',
    seq       INT UNSIGNED  NOT NULL DEFAULT 0 COMMENT '当日已分配序号',
    PRIMARY KEY (stat_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'RDMP 需求编号序列表';

-- 6. 字典类型表
CREATE TABLE IF NOT EXISTS t_sys_dict_type (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    dict_type  VARCHAR(64)     NOT NULL COMMENT '类型编码（REQ_TYPE 等）',
    name       VARCHAR(128)    NOT NULL COMMENT '显示名称',
    remark     VARCHAR(512)    NULL COMMENT '备注',
    status     TINYINT         NOT NULL DEFAULT 1 COMMENT '启用/停用',
    created_by VARCHAR(64)     NULL,
    updated_by VARCHAR(64)     NULL,
    created_at DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_dict_type (dict_type)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'RDMP 字典类型表';

-- 7. 字典项表
CREATE TABLE IF NOT EXISTS t_sys_dict_item (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    dict_type  VARCHAR(64)     NOT NULL COMMENT '所属类型',
    item_code  VARCHAR(32)     NOT NULL COMMENT '稳定 code，不可改（BR-13）',
    item_label VARCHAR(128)    NOT NULL COMMENT '展示文案，可改',
    sort       INT             NOT NULL DEFAULT 0 COMMENT '排序',
    color      VARCHAR(32)     NULL COMMENT '展示颜色（Element Plus 语义色）',
    status     TINYINT         NOT NULL DEFAULT 1 COMMENT '启用/停用',
    version    INT             NOT NULL DEFAULT 1 COMMENT '乐观锁（H04）',
    remark     VARCHAR(512)    NULL COMMENT '备注',
    created_by VARCHAR(64)     NULL,
    updated_by VARCHAR(64)     NULL,
    created_at DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_dict_type_item (dict_type, item_code),
    KEY idx_dict_type (dict_type)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'RDMP 字典项表';
