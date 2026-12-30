# Proposal

## Why

`pyagent/` Python/LangChain 实现已成为当前可运行、可验收的主工程，但仓库仍保留 7 个 Maven 模块、282 个 Java 文件、根 `pom.xml`、Java Dockerfile 及 9 个 Java 运维/冒烟脚本。这些资产已不参与 Python 构建、测试和运行，继续保留会误导 AI/新成员按 Java 模块开发，并让协作门禁、README 和忽略规则指向失效入口。

## What Changes

- **BREAKING（仓库内容层面）**：删除 Java 实现与构建资产：根 `pom.xml`、`Dockerfile`、`echannel-agent-app/`、`echannel-agent-common/`、`echannel-agent-core/`、`echannel-agent-gateway/`、`echannel-agent-graph/`、`echannel-agent-rdmp/`、`echannel-agent-runtime/` 及其 `target/` 构建产物。
- 删除仅服务 Java 进程的脚本：`scripts/demo-up.ps1`、`scripts/demo-up.sh`、`scripts/run-local.sh`、`scripts/e2e-smoke.ps1`、`scripts/e2e-smoke.sh`、`scripts/smoke-rdmp.sh`、`scripts/dead-code-report.ps1`、`scripts/dup-report.ps1`、`scripts/sloc-report.ps1`，以及 `scripts/__pycache__/` 本地产物。
- 清理失效的本地 IDE/构建配置：`.idea/misc.xml` 中的 Maven/JDK21 工程配置（`.idea/` 本身继续忽略，不提交）；`.vscode/settings.json` 若仅含 Java 空分析配置则删除或替换为 Python 项目设置。
- 更新当前生效配置与入口文档，使其以 Python 工程为准：
  - `.ai-collab/project.json` 的 `build_checks` 从 `mvn -q -DskipTests compile` 改为 Python 校验（`ruff check pyagent tests` + `pytest -q`，或按项目实际可运行门槛分级）。
  - `.ai-collab/contracts/path-whitelist.json` 移除已删除 Java 模块与 `pom.xml` 例外，加入 `pyagent/**/*`、`tests/**/*`、`pyproject.toml`、`uv.lock`、`Dockerfile.py`、`scripts/init_rdmp_db.py`、`scripts/run-pyagent.*` 等当前 Python 工程路径；保留 `echannel-agent-web/**/*`（用户决定保留 Vue 前端）。
  - `.claude/CLAUDE.md` 的模块地图从 Java 模块改为 `pyagent/` 包地图、`echannel-agent-web/`（保留但当前代理仍指向 Java 网关，需标注未适配）、`scripts/` 与 `tests/`。
  - `README.md` 移除或归档 Java 构建/启动/并行 A/B 章节，保留 Python 安装、启动、验收、配置说明；Java 历史信息只以“历史实现已移除，可从 Git 历史检索”的方式简要说明。
  - `.gitignore` 移除 Java/Maven 专用规则（`target/`、`*.class`、`*.jar`、`*.war`、`*.iml`、`.settings/`、`.classpath`、`.project`），保留 IDE、Node/Vue、Python、日志、数据与密钥规则。
- 保留仍被 Python 运行/验收依赖的资产：`pyagent/`、`tests/`、`pyproject.toml`、`uv.lock`、`Dockerfile.py`、`.env.example`、`scripts/run-pyagent.ps1`、`scripts/run-pyagent.sh`、`scripts/init_rdmp_db.py`、`scripts/mysql/01..04`、`scripts/agent-eval/`、`openspec/`（含既有 19 个主规范与所有变更记录）。
- 按用户确认保留：`echannel-agent-web/` Vue 前端（暂不删除，后续单独适配 Python 网关）、`spec.md`、`docs/`、Java 时期 `reports/*.md` 与 `.ai-collab/tasks/` 等历史记录；这些只做交叉引用检查，不删除。
- 修正仍引用 Java 默认值的当前 Python 配置/说明：例如 `.env.example`、`README.md` 中“Java 版默认 Redis 口令来自 `echannel-agent-common/.../redis.yml`”等已失效路径；不改变 Python 服务的外部 API 行为。

## Capabilities

### New Capabilities

- `repository-engineering-baseline`: 定义仓库在 Python/LangChain 单技术栈下的工程基线——保留/删除资产边界、Python 构建与测试入口、路径白名单、IDE/忽略规则、README 与 AI 协作入口的一致性，以及清理后的可验证状态。

### Modified Capabilities

- `dev-standards`: 既有开发规范中绑定 Java/Maven/Lombok/Spring 模块的强制条款，需随 Java 代码删除改为 Python/FastAPI/LangChain/LangGraph/SQLAlchemy 等价约束；与语言无关的条款（可判定、可追溯、单一响应信封、traceId、冲突以代码为准、规格与实现分离）保留并更新示例与出处。

## Impact

- **删除代码**：约 282 个 Java 文件、7 个 Maven 模块、根 `pom.xml`、Java 镜像构建文件和 9 个 Java 专用脚本；不影响 Git 历史，需要时可从清理前提交恢复。
- **保留前端**：`echannel-agent-web/` 仍在仓库内，但其 Vite 代理当前指向 Java 网关 `:8080`；清理后在前端适配前不可直接联调 Python 服务，README 需明确该状态。
- **保留依赖**：`scripts/mysql/` 是 Python 数据库初始化硬依赖；`scripts/agent-eval/` 是黑盒验收硬依赖；`openspec/specs/` 是行为基线，均不删除。
- **配置影响**：`.ai-collab` 门禁若不改，会因 `mvn` 不存在或白名单只允许 Java 路径而失败；本变更必须同步更新。
- **运行影响**：Python 服务端口 `9080/9081`、MySQL `rdmpdb`、Redis 键空间、REST/SSE/A2A/AG-UI 协议面均不变；本变更不修改 `pyagent/` 业务行为。
- **验收方式**：`ruff check pyagent tests`、`pytest -q`、Python 服务 `/health`、必要时 `scripts/run-pyagent.ps1 -NoEval` 或 agent-eval `--requires api,mock`；删除后全仓搜索不应再发现失效的 Java 构建入口引用（历史文档、openspec 历史归档与 Git 历史除外）。
