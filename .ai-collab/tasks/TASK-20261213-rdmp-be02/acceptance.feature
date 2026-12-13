Feature: RDMP BE-02 DDL 建表与字典初始化

  Background:
    Given 本地 MySQL 8.0.41 已启动且存在库 rdmpdb
    And mysql 客户端可执行 scripts/mysql 下脚本

  Scenario: S1 脚本可重复执行
    When 连续执行 01_schema.sql 与 02_dict_init.sql 各两次
    Then 两次均无报错退出
    And 字典项数量不变（幂等）

  Scenario: S2 七张表齐备且结构符合设计
    When 执行 SHOW TABLES
    Then 恰好包含 t_req_project / t_req_requirement / t_req_comment / t_req_history / t_req_code_seq / t_sys_dict_type / t_sys_dict_item
    And t_req_requirement 存在 uk_req_code 唯一键与 version 列默认 1
    And t_req_history 无 deleted 列（追加型）

  Scenario: S3 字典初始化完整
    When 查询 t_sys_dict_item 按 dict_type 分组
    Then REQ_TYPE 4 项、REQ_PRIORITY 4 项、REQ_STATUS_LABEL 8 项、PROJECT_STATUS 2 项
    And REQ_STATUS_LABEL 含 CLOSED 项且 label 含"归档"语义文案

  Scenario: S4 应用连通新库
    Given application.yml 默认数据源指向 rdmpdb
    When 启动 RdmpApplication
    Then /actuator/health 为 UP 且 db 组件 UP
