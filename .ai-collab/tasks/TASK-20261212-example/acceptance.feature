Feature: 脚手架自检

  Scenario: 契约四件套齐全
    Given 示例任务的四个文件已生成
    When  运行 check_contract.py
    Then  返回 PASS

  Scenario: 路径白名单可用
    Given 工作区只有 .ai-collab 下的示例改动
    When  运行 check_paths.py
    Then  返回 PASS

  Scenario: 追溯链完整
    Given trace.json 指向的四件套与证据都存在
    When  运行 check_trace.py
    Then  返回 PASS

  Scenario: 看板可生成
    Given 至少存在一个任务目录
    When  运行 gen_dashboard.py
    Then  生成 dashboard.html 且退出码为 0 或 1
