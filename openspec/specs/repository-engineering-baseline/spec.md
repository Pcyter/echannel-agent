# repository-engineering-baseline Specification

## Purpose

定义 Python/LangChain 主工程下仓库资产与开发入口的清理基线，确保 Java 构建残留被移除、Python 运行与验收所依赖的共享资产被保留，且文档和协作门禁不再指向失效命令。

## Requirements

### Requirement: Java 构建与进程资产退出主工程
仓库当前版本 SHALL NOT 包含 Maven 聚合构建、Java 模块源码、Java 容器镜像构建或仅用于启动/停止 Java 进程的脚本。`echannel-agent-web/` 作为独立 Vue 前端不受此要求约束；历史文档、历史评测报告和 Git 历史中的 Java 记录也不受此要求约束。

#### Scenario: 构建入口检查
- **WHEN** 在清理后的当前工作树检查构建入口
- **THEN** 根目录不存在 `pom.xml` 与 Java 版 `Dockerfile`，不存在 `echannel-agent-app/common/core/gateway/graph/rdmp/runtime` 模块目录

#### Scenario: Java 运维脚本检查
- **WHEN** 检查 `scripts/` 当前文件
- **THEN** 不存在仅面向 Java jar 启动、Java 端口冒烟或 Java 代码度量的脚本，Python 启动、数据库初始化和 agent-eval 脚本保持存在

### Requirement: Python 运行与验收共享资产保留
清理 SHALL 保留 Python 数据库初始化、黑盒评测和行为规范所依赖的资产，包括 `scripts/mysql/`、`scripts/agent-eval/`、`openspec/specs/`、`pyagent/`、`tests/`、`pyproject.toml`、`uv.lock`、`.env.example`、`Dockerfile.py` 与 `scripts/run-pyagent.*`。

#### Scenario: 数据库初始化仍可执行
- **WHEN** 按 README 执行 Python 数据库初始化
- **THEN** `scripts/init_rdmp_db.py` 仍能按顺序读取 `scripts/mysql/01..04`，不因清理丢失 SQL 文件

#### Scenario: 黑盒评测仍可执行
- **WHEN** Python 服务已启动并按 README 指定 9081/9080 地址运行 `scripts/agent-eval/eval.py`
- **THEN** 评测脚本与 `cases.json` 仍存在，且不需要恢复任何 Java 模块即可执行

### Requirement: 当前工程入口一致
README、AI 协作入口、构建检查和路径白名单 SHALL 以 `pyagent/`、`tests/`、Python 包管理与 `scripts/run-pyagent.*` 为当前主工程入口，MUST NOT 把 `mvn`、Java 模块路径或 Java 服务端口描述为可执行的当前开发流程。历史章节必须明确标注为历史记录或从 Git 历史检索。

#### Scenario: 新成员按 README 启动
- **WHEN** 新成员只阅读 README 的当前版本章节并执行启动步骤
- **THEN** 可完成依赖安装、数据库初始化与 Python 服务启动，不会被要求先执行 Maven 或启动 Java jar

#### Scenario: 协作门禁检查 Python 改动
- **WHEN** AI 协作门禁检查 `pyagent/` 或 `tests/` 下的变更
- **THEN** 路径白名单允许这些当前工程路径，构建检查调用 Python 工具而非 `mvn`

#### Scenario: 前端未适配状态可见
- **WHEN** README 描述保留的 `echannel-agent-web/`
- **THEN** 明确说明其现有开发代理仍面向已移除的 Java 网关，前端联调前需另行适配 Python 入口，不得宣称开箱即用

### Requirement: 忽略规则只覆盖当前技术栈与共享本地产物
`.gitignore` SHALL 保留 Python、Node/Vue、IDE、日志、运行数据与本地密钥规则，并移除仅对 Java/Maven 有意义的已失效规则；清理不得导致 `.env`、`.venv/`、`data/`、日志和前端 `node_modules/` 被误提交。

#### Scenario: Python 本地产物仍被忽略
- **WHEN** 本地生成 `.venv/`、`__pycache__/`、`.pytest_cache/`、`.env` 或 `data/`
- **THEN** `git status` 不显示这些本地产物为待提交文件

### Requirement: 清理后回归可验证
清理完成后 SHALL 至少执行 Python 静态检查与单元测试；涉及启动配置或数据库脚本调整时，还 SHALL 验证服务健康检查或一组 API mock 评测。验证结果 MUST 如实记录，不得把未执行的检查声明为通过。

#### Scenario: 静态检查与单测
- **WHEN** 清理改动完成
- **THEN** `ruff check pyagent tests` 与 `pytest -q` 的执行结果被记录；若存在既有失败，需区分清理前已有问题与本次引入问题

#### Scenario: 失效引用扫描
- **WHEN** 扫描当前生效的 README、`.claude/CLAUDE.md`、`.ai-collab/project.json` 与路径白名单
- **THEN** 不存在指向已删除 Java 构建文件或模块的可执行指令；历史文档与 openspec 归档中的引用不视为失败
