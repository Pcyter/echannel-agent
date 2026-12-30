# Design

## Context

仓库当前在 `pyagent` 分支：Python 实现全部为未跟踪新文件，Java 侧 286 个跟踪文件（7 模块源码 + 各 `pom.xml` + 根 `Dockerfile`）仍是 git 基线。清理必须以 git 跟踪路径为准删除，同时保证 `scripts/mysql/`、`scripts/agent-eval/`、`openspec/`、`echannel-agent-web/`、`docs/`、`reports/`、`spec.md` 等保留项（见 proposal Impact）不被误删。协作框架 `.ai-collab/` 的门禁（`gates/check_paths.py` 依 `path-whitelist.json` 校验）和 `build_checks` 当前指向 `mvn`，若不同步更新，清理后的任何协作任务都会 FAIL。

## Goals / Non-Goals

**Goals：**
- 用 `git rm`（对跟踪文件）与直接删除（对未跟踪本地产物）完成清理，删除结果可从 git 历史完整恢复。
- 清理后 Python 工程的验收链路（`ruff` → `pytest` → 服务 `/health` → agent-eval `--requires api,mock`）零回归。
- 协作门禁、README、`.claude/CLAUDE.md`、`.gitignore` 与新仓库形态一致，失效引用清零。

**Non-Goals：**
- 不修改 `pyagent/` 业务代码与行为（协议面、端口、错误码、Redis 键空间均不动）。
- 不适配 `echannel-agent-web/` 前端到 Python 网关（仅标注状态，适配是后续独立变更）。
- 不清理历史文档（`docs/`、`spec.md`、Java 时期 `reports/`、`.ai-collab/tasks/`）与 `openspec/` 归档中的 Java 记载。

## Decisions

### D1: 删除方式用 `git rm`，而非文件系统删除
**Decision**：对 286 个 git 跟踪的 Java 文件使用 `git rm -r`，使删除进入索引与提交历史；`target/`、`scripts/__pycache__/` 等未跟踪构建产物用文件系统删除。

**Rationale**：纯文件系统删除会留下一堆 "deleted" 未暂存状态，且 `.gitignore` 修改后不易核对；`git rm` 让 `git status` 直接反映清理内容，回滚 = `git checkout <旧提交>`。

**Alternatives**：`git filter-repo` 重写历史——会改写全部提交哈希，影响分支与远端协作，明确不采用。

### D2: 协作配置就地更新，不迁移框架
**Decision**：`.ai-collab/project.json` 的 `build_checks` 改为 `["uv run ruff check pyagent tests", "uv run pytest -q"]`（若环境无 uv 则退化为 `.venv/Scripts/python -m ...`，实施时按实际运行环境定稿）；`path-whitelist.json` 的 allow 列表替换为 Python 工程路径并保留 `echannel-agent-web/**/*`、`scripts/**/*`、`openspec/**/*`、`docs/**/*`、`README.md`、`.gitignore`、`CLAUDE.md`、`spec.md`、`reports/**/*`；删除全部指向已删 `pom.xml` 的 exceptions。

**Rationale**：协作框架本身语言无关，改造点集中在两个 JSON；保留框架可延续既有门禁流程与任务历史。历史 `deny` 规则中 `**/pom.xml` 等条目保留无害（防止 Java 构建文件再次进入仓库），但 `**/Dockerfile` 的 deny 需改为放行 `Dockerfile.py`（或按 deny 例外机制处理），实施时核对 `gates/check_paths.py` 的匹配语义。

**Alternatives**：整体移除 `.ai-collab/`——会丢失协作流程与 146 条任务记录，用户选择保留历史资料，不采用。

### D3: README 重构而非双轨保留
**Decision**：README 顶部改为 Python 工程说明（安装/启动/验收/配置，内容取自现 405–474 行的 Python 章节）；Java 章节（1–400 行）压缩为一段“历史实现说明”：指向 `git log` 检索与 `openspec/changes/` 归档，不再包含可执行的 `mvn`/`demo-up` 指令；“与 Java 版并行 A/B”小节删除。

**Rationale**：Java 已不可运行（模块将删除），保留可执行 Java 指令违背 `repository-engineering-baseline` 的“入口一致”要求；历史信息走 git 历史与归档即可。

**Alternatives**：Java 章节整体移入 `docs/`——docs 本身是 Java 时期历史资料，README 只留一个指针更干净；实施时可二选一，倾向 README 内嵌一段 + docs 原样保留。

### D4: `.gitignore` 精简而非推倒重写
**Decision**：移除 `target/`、`out/`、`*.class`、`*.jar`、`*.war`、`*.iml`、`.settings/`、`*.classpath`、`.project` 等 Java 专用行；保留 `dump.rdb`/`*.rdb`（Redis 本地转储仍可能落仓库根）；其余 Python/Node/IDE/日志/数据/密钥规则不动。`.idea/misc.xml`（Maven 项目导入）与 `.vscode/settings.json`（仅 Java null-analysis 一项）为未跟踪本地产物，直接删除 `.idea/misc.xml`；`.vscode/settings.json` 删除或替换为空 `{}`/Python 设置，实施时按是否需要保留空文件决定。

**Rationale**：`.idea/`、`.vscode/` 本身在 ignore 列表，属本地文件，删除不影响仓库跟踪内容；`*.jar`/`target` 等规则在 Java 代码删除后失去意义，但保留亦无害——为满足“忽略规则只覆盖当前技术栈”的要求，选择移除。

**Alternatives**：全部保留 Java ignore 行以防未来再引入 Java——与 spec 要求冲突，不采用。

### D5: 验收分层执行，评测按需
**Decision**：清理完成后的回归验证分两级：必做——`uv run ruff check pyagent tests` + `uv run pytest -q` + 失效引用 grep（对 README、`.claude/CLAUDE.md`、`.ai-collab` 两个 JSON、`.env.example` 扫 `mvn`/`echannel-agent-(app|common|core|gateway|graph|rdmp|runtime)`/`8080`–`8085`）；可选——`scripts/run-pyagent.ps1 -NoEval` 启动 + `GET /health`。agent-eval `--requires api,mock` 需要 MySQL/Redis 环境，列为可选项，若本机环境可用则执行。

**Rationale**：清理不触碰 `pyagent/` 源码，单测 + 静态检查已覆盖主要回归面；启动级验证依赖本地 DB，属环境依赖而非代码回归。`.env.example` 中引用 `echannel-agent-common/.../redis.yml` 的默认口令说明需改为直接给出默认值或环境变量名。

## Risks / Trade-offs

- **[误删共享资产]** → Mitigation：删除前用 `git ls-files` 核对每一项在保留清单内；删除后立即跑 `pytest`（其中 `test_rdmp_smoke` 依赖 `scripts/mysql` 语义）验证共享资产未受损。
- **[协作门禁语义破坏]** `gates/check_paths.py` 的 deny 优先级与 exceptions 结构改动可能引入新 FAIL → Mitigation：修改后用一个临时任务卡跑 `run_all.py` 干跑验证；无法即时验证时在任务清单中标注为需人工确认项。
- **[README Java 章节裁剪丢失信息]** → Mitigation：被删内容可从 git 历史与 `docs/`、`reports/` 检索；README 保留一段历史说明与检索指引。
- **[前端联调不可用]** `echannel-agent-web` 的 Vite 代理指向 8080 → Mitigation：README 明确“前端未适配 Python 网关，联调前需改 `vite.config.ts` 代理指向 9080”；不做代码修改。
- **[回滚]** 清理为单次提交，回滚 = `git revert` 或 checkout 清理前提交，Python 未跟踪文件不受影响。

## Migration Plan

1. 前置确认：`git status` 干净基线（除既有未跟踪 Python 文件）；记录当前 HEAD。
2. `git rm -r` Java 模块目录、`pom.xml`、`Dockerfile`；删除 9 个 Java 专用脚本与 `scripts/__pycache__/`；删除 `.idea/misc.xml`，处理 `.vscode/settings.json`。
3. 更新 `.gitignore`、`.ai-collab/project.json`、`.ai-collab/contracts/path-whitelist.json`、`.claude/CLAUDE.md`、`README.md`、`.env.example` 失效引用。
4. 回归：ruff + pytest + 失效引用 grep；（可选）启动服务 + `/health`。
5. 提交（单一提交，信息注明“Java 实现移除，可从历史恢复”）；不合并、不推送，等用户指令。

## Open Questions

- `.vscode/settings.json` 删除还是替换为空 JSON：默认删除（目录由 ignore 覆盖），不影响跟踪内容。
- `uv` 是否为团队标准命令：默认假设是（README 已用 `uv sync`），否则构建检查退化为 `.venv/Scripts/python -m`。
