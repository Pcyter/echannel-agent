# echannel-agent · AI 协作入口

本仓库采用 **契约驱动的多角色协作流程**。任何 AI 工具（Claude Code / WorkBuddy / Codex）进入本仓库，
先读 `.ai-collab/README.md`，再按当前角色读 `.ai-collab/roles/<角色>.md`。

## 五秒版

1. **Opus**（组长）判档并拆需求 → 产出 `.ai-collab/tasks/<id>/` 下的四件套
2. **Terra**（测试）在 Sol 开工**之前**把验收标准写成 Given-When-Then 并评审通过
3. **Sol**（开发）按契约实现，只改 `task.md` 的 `allowed_paths` 与白名单允许的路径
4. **Opus** 终审：`python .ai-collab/gates/run_all.py <task-id>` 全绿才放行

## 开发规约

写代码、评审代码、生成任务卡之前先读 `.claude/skills/dev-standards/SKILL.md`：条款编号 `A`（阿里基线）/`P`（本项目铁律），评审按"阻断项 / 建议项 / 项目约定项"三段输出并引用条款号。

## 强度档位

| 档 | 触发条件 | 走什么 |
|---|---|---|
| S | 单文件、≤50 行、纯 bugfix | 直接改，`trace.json` 留记录，不建卡 |
| M | 单模块、1–5 文件 | 任务卡 + 验收场景 + 契约/路径门禁 |
| L | 跨模块 / 新功能 / 迁移 / 涉及资金与权限 | 全四角色 + 三道门禁 + 看板 |

默认档位：`M`。改档由 Opus 决定并记入决策日志。

## 项目事实（AI 开工前必读，每个项目必须填）

### 模块地图

- `pyagent/` — Python/FastAPI + LangChain/LangGraph 主工程：`runtime/`（对话 ReAct、模型网关、守护链、SSE、工具）、`rdmp/`（需求平台领域与 SQLAlchemy）、`graph/`（审批工作流/HITL/checkpoint）、`interop/`（A2A/AG-UI）、`gateway/`（路由、CORS、限流）、`session/`（会话与历史存储），顶层 `errors.py`/`tracing.py`/`config.py` 为统一信封、trace 与配置基础件
- `tests/` — pytest 单元/集成测试（含从冒烟脚本移植的 RDMP 用例）
- `echannel-agent-web/` — Vue 3 + Vite 前端（保留）；其代理默认仍指向已移除的旧 Java 网关 8080，联调 Python 9080 前需按 README 调整
- `scripts/` — `run-pyagent.*` 启动脚本、`init_rdmp_db.py` 建库、`mysql/` 初始化 SQL（Python 硬依赖）、`agent-eval/` 黑盒评测套件

### 工程红线

- 契约不全不开工；无验收标准的任务不进队列
- 白名单外文件一律不碰（依赖清单、构建配置、`.env.*`、部署脚本需人工确认）
- 涉及生产变更 / 合规 / 资金的操作，人工复核，AI 输出不自动放行
- 门禁 FAIL 不得宣称完成；WARN 必须解释并记入决策日志

### 高风险清单

- 同名/相似实体：（待补充：同名易混的表/集合）
- 敏感字段与脱敏要求：（待补充：脱敏字段与禁止回写规则）
- 幂等/重试语义：（待补充：重试/补发是否重复扣减）
- 格式口径（时间/金额/枚举）：（待补充：时间/金额/枚举口径）

> 以上四类是本项目最容易出事故的点。新的坑被纠正两次，就补一条到这里，并加进 `acceptance.feature`。

## 路径约定

脚手架位于 git 根 `.ai-collab`，所有白名单与任务卡路径均相对 git 根。

## 红线

- 契约不全不开工；无验收标准的任务不进队列
- 白名单外文件一律不碰（依赖清单、构建配置、`.env.*`、部署脚本需人工确认）
- 涉及生产变更 / 合规 / 资金的操作，人工复核，AI 输出不自动放行
- 门禁 FAIL 不得宣称完成；WARN 必须解释

完整方案见 `.ai-collab/README.md`；失败处理见 `.ai-collab/failures/playbook.md`。
