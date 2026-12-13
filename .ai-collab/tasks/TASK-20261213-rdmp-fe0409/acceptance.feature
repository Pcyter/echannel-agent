Feature: RDMP 前端业务页面 FE-04~09

  Background:
    Given dev server 已启动，后端 8084 在线（网关 /api/rdmp）
    And 页面经顶栏切换：对话 / 需求 / 项目 / 字典 / 网关

  Scenario: S1 需求看板
    When 打开需求视图
    Then 统计卡片显示 8 状态计数（/stats）
    And 列表支持 status/priority/type/keyword 过滤与分页（U06 口径）
    And 新建弹层提交后按钮置灰防重、成功后刷新列表

  Scenario: S2 需求详情编辑
    When 选中需求打开详情
    Then 字段可编辑（title/description/type/priority/owner/reviewer/expectDate）带 version 提交
    And 1005 时提示"数据已被他人修改"并自动刷新详情

  Scenario: S3 流转按钮
    Then 仅当前状态可用动作可点击（8 动作状态机）
    And approve/reject 仅 reviewer 身份可见（C05）；1008 提示"仅审批人可执行"

  Scenario: S4 评论区与历史时间线
    Then 评论正序展示、发表后刷新（U10）
    And 历史倒序 el-timeline，枚举 code 经字典翻译展示（U11+BR-14）

  Scenario: S5 项目管理页
    Then 创建（编码规则提示）、列表含归档标签、归档需确认（U01-U04）

  Scenario: S6 字典管理页
    Then 类型切换、项表格 CRUD、code 列不可编辑、停用开关、引用项删除显示 1009 文案（O01-O05）

  Scenario: S7 typecheck
    When npm run typecheck
    Then 零错误
