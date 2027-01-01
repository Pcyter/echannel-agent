-- ============================================================
-- RDMP 增量脚本 05：用户登录与会话表 + 内置账号占位行
-- 背景：add-rdmp-user-auth（用户登录与用户管理）
-- 口径：01_schema.sql 已含相同定义；本脚本仅对旧库补表与内置账号，
--       幂等可重复执行（按 01→02→03→04→05 建库不会报错）。
-- 密码：占位 password_hash='' 由应用启动时 UserInitializer 回填 BCrypt，
--       不把默认密码哈希写死在 SQL；已有哈希不会被覆盖。
-- 执行：mysql --default-character-set=utf8mb4 -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/05_user_auth.sql
-- ============================================================

SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS t_sys_user (
    id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    username            VARCHAR(64)     NOT NULL COMMENT '登录名（唯一）',
    password_hash       VARCHAR(100)    NOT NULL DEFAULT '' COMMENT 'BCrypt 密码哈希（空值由启动初始化回填）',
    display_name        VARCHAR(64)     NOT NULL COMMENT '显示名',
    role                VARCHAR(16)     NOT NULL DEFAULT 'USER' COMMENT '角色：ADMIN / USER',
    status              TINYINT         NOT NULL DEFAULT 1 COMMENT '1 启用 / 0 停用',
    must_change_password TINYINT        NOT NULL DEFAULT 1 COMMENT '1 下次登录强制改密',
    version             INT             NOT NULL DEFAULT 1 COMMENT '乐观锁',
    last_login_at       DATETIME(3)     NULL COMMENT '最近登录时间',
    created_by          VARCHAR(64)     NULL,
    updated_by          VARCHAR(64)     NULL,
    created_at          DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at          DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_sys_user_username (username),
    KEY idx_sys_user_role_status (role, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'RDMP 用户表';

CREATE TABLE IF NOT EXISTS t_sys_login_session (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    user_id     BIGINT UNSIGNED NOT NULL COMMENT '用户 ID',
    token_hash  CHAR(64)        NOT NULL COMMENT 'SHA-256(Token) 摘要，不存明文',
    expires_at  DATETIME(3)     NOT NULL COMMENT '过期时间（不滑动续期）',
    revoked_at  DATETIME(3)     NULL COMMENT '撤销时间',
    created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_login_session_token_hash (token_hash),
    KEY idx_login_session_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'RDMP 登录会话表';

INSERT INTO t_sys_user (username, password_hash, display_name, role, status, must_change_password, version, created_by)
SELECT 'admin', '', '管理员', 'ADMIN', 1, 1, 1, 'system'
WHERE NOT EXISTS (SELECT 1 FROM t_sys_user WHERE username = 'admin');

INSERT INTO t_sys_user (username, password_hash, display_name, role, status, must_change_password, version, created_by)
SELECT 'user01', '', '用户01', 'USER', 1, 1, 1, 'system'
WHERE NOT EXISTS (SELECT 1 FROM t_sys_user WHERE username = 'user01');

INSERT INTO t_sys_user (username, password_hash, display_name, role, status, must_change_password, version, created_by)
SELECT 'user02', '', '用户02', 'USER', 1, 1, 1, 'system'
WHERE NOT EXISTS (SELECT 1 FROM t_sys_user WHERE username = 'user02');

INSERT INTO t_sys_user (username, password_hash, display_name, role, status, must_change_password, version, created_by)
SELECT 'user03', '', '用户03', 'USER', 1, 1, 1, 'system'
WHERE NOT EXISTS (SELECT 1 FROM t_sys_user WHERE username = 'user03');

INSERT INTO t_sys_user (username, password_hash, display_name, role, status, must_change_password, version, created_by)
SELECT 'user04', '', '用户04', 'USER', 1, 1, 1, 'system'
WHERE NOT EXISTS (SELECT 1 FROM t_sys_user WHERE username = 'user04');

INSERT INTO t_sys_user (username, password_hash, display_name, role, status, must_change_password, version, created_by)
SELECT 'user05', '', '用户05', 'USER', 1, 1, 1, 'system'
WHERE NOT EXISTS (SELECT 1 FROM t_sys_user WHERE username = 'user05');
