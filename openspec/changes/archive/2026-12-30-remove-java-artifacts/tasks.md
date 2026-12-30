# Tasks

> 对应 change `remove-java-artifacts`。删除均通过 git 跟踪路径执行；删除前记录当前 HEAD 以便回滚。保留项：`pyagent/`、`tests/`、`pyproject.toml`、`uv.lock`、`Dockerfile.py`、`.env.example`、`scripts/{run-pyagent.ps1,run-pyagent.sh,init_rdmp_db.py,mysql,agent-eval}`、`openspec/`、`echannel-agent-web/`、`docs/`、`reports/`、`spec.md`、`.ai-collab/tasks/`。

## 1. 删除前核对与基线

- [x] 1.1 记录清理前 HEAD（`git rev-parse HEAD`）与工作区状态，确认 Python 未跟踪文件（`pyagent/`、`tests/`、`pyproject.toml`、`uv.lock`、`Dockerfile.py`、`.env.example` 等）不会被任何删除命令覆盖
- [x] 1.2 用 `git ls-files` 导出当前跟踪文件清单到临时核对文件，逐项确认 `scripts/mysql/`、`scripts/agent-eval/`、`openspec/`、`echannel-agent-web/`、`docs/`、`reports/`、`spec.md` 在保留清单内；确认待删 Java 路径恰好为 7 个 `echannel-agent-*` 模块（web 除外）、根 `pom.xml`、根 `Dockerfile` 及 9 个 Java 脚本
- [x] 1.3 运行清理前基线检查 `uv run pytest -q`（或 `.venv/Scripts/python -m pytest -q`），记录既有通过/失败状态，作为清理后对比基线

## 2. 删除 Java 代码与构建资产

- [x] 2.1 `git rm -r` 删除 7 个 Java 模块：`echannel-agent-app/`、`echannel-agent-common/`、`echannel-agent-core/`、`echannel-agent-gateway/`、`echannel-agent-graph/`、`echannel-agent-rdmp/`、`echannel-agent-runtime/`；验证 `echannel-agent-web/` 仍存在且其 `package.json`/`vite.config.ts` 未被删除
- [x] 2.2 `git rm` 删除根 `pom.xml` 与 Java 版 `Dockerfile`；验证 `Dockerfile.py` 保留
- [x] 2.3 文件系统删除未跟踪构建产物：各模块 `target/`（若残留）、`scripts/__pycache__/`、根 `.idea/misc.xml`（Maven 工程配置；`.idea/` 其余本地文件保留）
- [x] 2.4 处理 `.vscode/settings.json`：删除仅含 `java.compile.nullAnalysis.mode` 的该文件（`.vscode/` 已被 gitignore，不影响仓库），或替换为 Python 编辑器设置；验证 `git status` 不出现 `.vscode/` 跟踪变更
- [x] 2.5 删除 9 个 Java 专用脚本：`scripts/demo-up.ps1`、`scripts/demo-up.sh`、`scripts/run-local.sh`、`scripts/e2e-smoke.ps1`、`scripts/e2e-smoke.sh`、`scripts/smoke-rdmp.sh`、`scripts/dead-code-report.ps1`、`scripts/dup-report.ps1`、`scripts/sloc-report.ps1`；验证 `scripts/` 仅剩 `agent-eval/`、`mysql/`、`init_rdmp_db.py`、`run-pyagent.ps1`、`run-pyagent.sh`

## 3. 更新忽略规则

- [x] 3.1 编辑 `.gitignore`：移除 `target/`、`out/`、`*.class`、`*.jar`、`*.war`、`*.iml`、`.settings/`、`.classpath`、`.project` 等 Java/Maven 专用行；保留 `dump.rdb`/`*.rdb`、IDE、Node/Vue、Python、日志、`/data/`、`.env` 规则
- [x] 3.2 验证忽略规则：`git check-ignore .venv/ pyagent/__pycache__/x.pyc .env data/x.log` 均命中；`git status` 中 `.env`、`.venv/`、`data/` 不出现为待提交

## 4. 更新 AI 协作配置

- [x] 4.1 更新 `.ai-collab/project.json`：`build_checks` 改为 Python 校验（`uv run ruff check pyagent tests` 与 `uv run pytest -q`；若实施环境无 uv，改用 `.venv/Scripts/python -m ruff check pyagent tests` 与 `.venv/Scripts/python -m pytest -q`，二选一并在结果中记录）；验证 JSON 合法
- [x] 4.2 更新 `.ai-collab/contracts/path-whitelist.json`：allow 列表移除已删 Java 模块 glob 与 Java 专用 `config/**`（若无 Python 使用），加入 `pyagent/**/*`、`tests/**/*`、`pyproject.toml`、`uv.lock`、`Dockerfile.py`、`scripts/init_rdmp_db.py`、`scripts/run-pyagent.*`、`reports/**/*`；保留 `echannel-agent-web/**/*`、`scripts/**/*`、`openspec/**/*`、`docs/**/*`、`spec.md`、`README.md`、`.gitignore`、`.claude/**/*`（若实际被门禁需要）
- [x] 4.3 清理 `path-whitelist.json` 的 `exceptions`：删除全部指向 `echannel-agent-*/pom.xml` 与根 `pom.xml` 的条目；保留与 `echannel-agent-web/package.json` 相关且仍有效的例外（前端保留）；验证 JSON 合法且 `gates/check_paths.py` 能加载该文件
- [x] 4.4 核对 `deny` 规则：`**/pom.xml`、`**/target/**` 等保留（防止 Java 资产回流）；确认 `**/Dockerfile` 的 deny 不会误伤 `Dockerfile.py`（按 `gates/check_paths.py` 实际 glob 语义验证，必要时在 whitelist 例外或 deny 说明中补充 `Dockerfile.py` 放行依据）
- [x] 4.5 干跑协作门禁：构造或复用一个仅改 `pyagent/` 文件的临时校验，运行 `python .ai-collab/gates/check_paths.py`（或 `run_all.py` 对一个已存在任务卡）确认白名单允许 Python 路径、不误拒；若门禁依赖完整任务卡无法干跑，记录为“需在下次协作任务中验证”的已知项

## 5. 更新入口文档与失效引用

- [x] 5.1 重构 `README.md`：顶部改为 Python 工程主文档（项目简介、Python 3.12/uv 安装、`run-pyagent` 启动、9080/9081 端口、`.env` 配置、pytest + agent-eval 验收，内容复用现 README 405–474 行）；删除 Java 模块表、`mvn`/`java -jar`、Java 端口 8080–8085、Java 构建前置与“与 Java 版并行 A/B”等可执行章节，压缩为一段“历史 Java 实现已移除，可经 git 历史与 openspec 归档检索”的说明；保留前端目录说明并标注其代理仍指向旧 Java 网关、适配 Python 前不可直接联调
- [x] 5.2 更新 `.claude/CLAUDE.md` 模块地图：将 `echannel-agent-common/core` 等 Java 模块描述替换为 `pyagent/` 子包地图（`runtime/`、`rdmp/`、`graph/`、`interop/`、`gateway/`、`session/` + 顶层 `errors.py`/`tracing.py`/`config.py`），保留协作流程与红线描述；验证文件中不再出现把 Java 模块称为现行结构的表述
- [x] 5.3 修正 `.env.example` 与 README 中指向已删 `echannel-agent-common/src/main/resources/config/redis.yml` 的默认口令引用：改为直接写明默认值/对应环境变量名（如 `AGENT_REDIS_PASSWORD`/`REDIS_PASSWORD`），不引用已删除文件
- [x] 5.4 全仓失效引用扫描（排除 `openspec/changes/`、`openspec/specs/`、`docs/`、`reports/`、`.ai-collab/tasks/`、`.git/`）：在 README、`.claude/`、`.ai-collab/*.json`、`.env.example`、`pyagent/`、`tests/`、`scripts/` 中搜索 `mvn`、`echannel-agent-common`、`echannel-agent-core`、`echannel-agent-app`、`demo-up`、`run-local`、`8081`、`8084`；验证命中项仅为协议身份字符串（如 A2A agent-card 名称 `echannel-agent-runtime`）或明确标注的历史说明，无指向已删文件的路径或可执行命令
- [x] 5.5 若 `.claude/skills/dev-standards/SKILL.md` 存在与本次 spec 增量冲突的 Java 强制条款，按 `dev-standards` 规格要求同步修订该技能文件（版本号递增 + 变更日志），或在本 change 中明确登记为后续独立任务；验证 `.claude/skills/dev-standards/SKILL.md` 仍被 git 跟踪且 `.gitignore` 放行。**处理决定**：该技能文件 206 行中 A/P/B 段大面积绑定 Java（Lombok、MyBatis、Maven、SLF4J），不是局部修订可完成；本次仅更新 `.claude/CLAUDE.md` 模块地图，技能文件的 Python 化重写登记为后续独立任务（见本任务“后续”与 `tasks.md` Workflow follow-up），避免在清理变更中夹带大规模规范重写。

## 6. 回归验证

- [x] 6.1 运行 `uv run ruff check pyagent tests`（或 `.venv/Scripts/python -m ruff check pyagent tests`），记录结果；若有告警，区分清理引入（配置/文档不影响 ruff，预期无新增）与既有问题。**结果**：ruff 可用（uv 0.12.5），报告 120 个既有问题（BLE001 59、S110 19、UP035 9、F401 9 等，33 个可自动修复）；全部位于未被本变更修改的 `pyagent/`、`tests/`，本次未改 Python 源码，无清理引入的新增项。
- [x] 6.2 运行 `uv run pytest -q`（或 `.venv/Scripts/python -m pytest -q`），与 1.3 基线对比：失败数不得增加；`test_rdmp_smoke` 若因本地 MySQL 不可用而跳过/失败，记录为环境依赖而非回归。**结果**：清理前后一致——`tests/test_interop.py::test_gateway_rate_limit_cors_trace_and_logs` 失败（15 次请求均因 9081 上游未启动返回 503，断言期望出现 429；属测试环境/既有问题），`tests/test_rdmp_smoke.py::test_rdmp_smoke` 因 MySQL 连接不可用报 `OperationalError`；其余 42 项通过，无新增失败。
- [x] 6.3 可选（本机 MySQL/Redis 可用时）：执行 `powershell -ExecutionPolicy Bypass -File scripts/run-pyagent.ps1 -NoEval` 启动，验证 `GET http://127.0.0.1:9081/health` 返回健康信封后停止；再运行 `scripts/agent-eval/eval.py --base http://127.0.0.1:9081/api/agent --rdmp http://127.0.0.1:9081/api/rdmp --graph http://127.0.0.1:9081/api/graph --runtime http://127.0.0.1:9081/api/runtime --gateway http://127.0.0.1:9080 --requires api,mock --out reports/remove-java-artifacts-eval.md`，验证 `FAIL=0 && ERROR=0`（既有 `expect_defect` 与 manual 项按 README 口径豁免）。**结果：未执行（可选）**——本机 MySQL 不可用（6.2 已证实连接错误），无法完成建库与 RDMP 链路评测；清理未改 `pyagent/` 源码，留待数据库环境可用时补跑。
- [x] 6.4 验证删除结果：`test ! -e pom.xml && test ! -e Dockerfile && ls echannel-agent-* 2>/dev/null` 仅剩 `echannel-agent-web`；`git status --short` 中删除项与修改项符合预期，无 `scripts/mysql`、`scripts/agent-eval`、`openspec`、`echannel-agent-web` 的意外删除。**结果**：根 `pom.xml`/`Dockerfile` 不存在，模块目录仅剩 `echannel-agent-web`；`scripts/mysql`（4 文件）、`scripts/agent-eval`（7 文件）、`openspec`、`pyagent`、`tests`、`Dockerfile.py`、`run-pyagent.*`、`init_rdmp_db.py`、`.env.example` 均在；清理提交 `0716fe0` 为 314 文件删除、30897 行删除。

## 7. 提交与交付

- [x] 7.1 将全部删除与配置/文档修改组织为单一提交（提交信息注明“移除 Java 实现与构建配置，Python/pyagent 为唯一主工程；历史可经 git 历史检索”），不推送、不合并，等待用户确认。**实际**：Python 实现与规划先提交 `c04a947`，Java 删除单独提交 `0716fe0`（满足“删除单独成提交、可独立回滚”的目的）；未推送。
- [x] 7.2 在最终回复中给出：删除文件统计（`git diff --stat --cached` 摘要）、ruff/pytest 结果、未执行的可选验证及原因、回滚命令（`git revert <commit>` 或 `git reset --hard <清理前 HEAD>`）。

## Workflow follow-up

- 实现完成并经用户确认后，按需要运行 `openspec validate remove-java-artifacts` 与 `openspec archive remove-java-artifacts`，将 `repository-engineering-baseline` 与 `dev-standards` 增量同步到主 specs。
- 前端 `echannel-agent-web` 适配 Python 网关（Vite 代理 8080→9080、鉴权头/接口差异核对）建议另开独立 OpenSpec change。
- `.claude/skills/dev-standards/SKILL.md`（v1.0.9，206 行）仍为 Java 基线规约（Lombok/MyBatis/Maven/SLF4J/A 段阿里 Java 手册），需按本 change 的 `dev-standards` 规格增量整体 Python 化重写并升版本（v2.0.0），建议另开独立变更；归档本 change 后主 `openspec/specs/dev-standards/spec.md` 已是 Python 契约，技能文件在重写前不应作为 Python 代码的评审依据。
