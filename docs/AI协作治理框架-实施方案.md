# AI 项目管理协作框架 — 实施方案

> 状态：**待确认**。本阶段只输出本方案；框架文件（AGENTS.md / CODING_STANDARDS.md / CONTRIBUTING.md / docs/adr/）在确认后落地。
> 基于 2026-12-12 22:40 的项目实况扫描，所有结论有源码/文件铁证，不沿用历史结论。

---

## 1. 一句话目标

给项目补一套**AI 接手即可执行的协作契约**：谁来干、按什么规则干、改完怎么验、决策怎么留痕。解决当前"任何 AI 接手都靠翻聊天记录猜规则"的问题。

**不碰代码、不改配置、不动已推送的 git 历史。**

---

## 2. 现状铁证

| 结论 | 证据 |
| --- | --- |
| 无任何 AI 协作入口文件 | 根目录扫描：无 `AGENTS.md` / `CLAUDE.md` / `CONTRIBUTING.md` / `CODING_STANDARDS.md` / `docs/adr/` |
| 治理缺口已被自己记录 | `ARCHITECTURE.md:164` 将"非 git 仓库；无 CODING_STANDARDS.md / CONTRIBUTING.md / ADR"列为 P2 技术债（注：git 仓库本轮已补建并推送，该项部分过期） |
| 已有四份文档但无优先级声明 | 根目录仅 `README.md`、`ARCHITECTURE.md`、`P3-协作框架执行方案.md`、`项目运行测试方案.md`；AI 不知道先读哪份、以哪份为准 |
| 工作记忆仅一份日志 | `.workbuddy/memory/2026-12-12.md`，无长期项目约定文件 `MEMORY.md` |
| 决策散落在聊天记录 | "并发放 P1"、"保留远程历史不 force push"、"`.workbuddy/` 不入库"等决策均未固化，`ARCHITECTURE.md:172` 已建议另建 `docs/adr/` |
| 已知风险无红线约束 | 审批身份伪造、状态竞态、模型无超时三个硬问题（review 核实）没有写入任何"改动需专项 review"的禁区清单 |

---

## 3. 框架设计：四件文件各管一件事

| 文件 | 定位 | 管什么 | 不管什么 |
| --- | --- | --- | --- |
| `AGENTS.md` | **AI 入口契约（核心）** | 阅读顺序、分层依赖红线、安全禁区、任务分工协议、改动后同步义务、验收命令 | 不复述架构细节，事实性内容指向 `ARCHITECTURE.md` |
| `CODING_STANDARDS.md` | 编码约定 | Java 21 / Spring Boot 4、record 优先、命名、异常与降级、日志带 traceId、测试要求、提交格式 | 不写业务流程 |
| `CONTRIBUTING.md` | 协作流程 | 任务认领→拆解→执行→评审→验证→提交的流转；两轴 review 法；验收门槛 | 不写编码细节 |
| `docs/adr/` | 决策留痕 | 已发生的关键架构/工程决策，一条一文件，状态与后果 | 不写待办清单 |

**防冲突原则**：`AGENTS.md` 是唯一入口，只读它就能定位"改哪、怎么验"；其余三份是被它引用的细则。绝不让 `AGENTS.md` 变成第二个 README。

---

## 4. AGENTS.md 内容骨架（核心交付物）

### 4.1 开局必读顺序

1. `AGENTS.md`（本文件）→ 2. `ARCHITECTURE.md`（实际是什么）→ 3. `README.md`（声明应该是什么，注意可能滞后）→ 4. 目标模块源码 → 5. `项目运行测试方案.md`（验收口径）

冲突时优先级：**源码 > ARCHITECTURE.md > README.md > 方案类 md**。

### 4.2 分层依赖红线

- 依赖方向固定 `app → {model, tools} → core`，core 不得依赖上层（源码已实证无反向调用）
- 跨层调用必须先建 ADR，禁止"先改后补"
- 新增 Bean 若与 `@Primary GuardedModelGateway` 形成模型通道旁路，视为破坏出网守门，禁止

### 4.3 安全禁区（改动需专项 review + 单测）

- 守门链路：`DefaultDataClassifier` / `DefaultMasker` / `GuardedModelGateway` / `TraceIdFilter`
- 审批链路：`ApprovalService` / `AdminController`（含两个已核实硬问题：身份取自客户端头/body、check-then-set 竞态）
- 工具白名单：`ToolRegistry.require()`（当前生产零调用，README"默认拒绝"在白名单层空转）
- 审计与 trace：`AuditService` / `TraceContext`（ThreadLocal，并发改动必须显式透传）

### 4.4 AI 任务协作协议（"项目管理"落点）

| 角色 | 职责 | 交付物 |
| --- | --- | --- |
| 统筹 | 拆任务、定优先级、控边界、最终验收 | 任务清单 + P0/P1 排序 |
| 架构 | 契约与依赖方向把关、ADR 起草 | ADR + 影响面清单 |
| 开发 | 按契约实现，不越改动边界 | 代码 + 单测 |
| 测试 | 补用例、跑验收、报缺口 | 测试报告 + 覆盖缺口 |
| 评审 | Standards / Spec 两轴分离审查 | 分严重级别的发现清单 |

**任务粒度**：P0 = 阻塞验收 / 安全硬问题；P1 = 能力缺口；P2 = 体验与治理优化。
**状态流转**：待认领 → 进行中 → 待评审 → 完成；每个任务必须有 DoD（可执行的验收命令 + 预期结果）。

### 4.5 改动后同步义务（防文档漂移）

| 你改了什么 | 必须同步 |
| --- | --- |
| 模块依赖 / 核心契约 | `ARCHITECTURE.md` + ADR |
| 安全链路任一环 | 专项 review 记录 + 单测 |
| P3 编排 / 判分规则 | `ARCHITECTURE.md` + `项目运行测试方案.md` 对应用例 |
| 配置默认值 | `README.md` 配置表 + `ARCHITECTURE.md` |
| 新增接口 | `README.md` 接口表 + e2e 冒烟脚本 + 测试方案 |

### 4.6 验收命令（固定三件套）

```
mvn -q test                        # 全绿；JDK21 agent 警告非失败
mvn -q -DskipTests package         # 出包
bash scripts/e2e-smoke.sh          # 8 段冒烟；Windows 优先 .ps1（第7段 .sh 版不校验返回值）
git status -sb                     # 确认无 target/.workbuddy/.idea 混入
```

### 4.7 明令禁止

- `force push`、删远程已有文件（远程历史 `ce32a97 → abbfabb` 必须保留）
- 明文密钥入库（当前仅 `${REDIS_PASSWORD:}` 占位符，保持）
- 提交 `target/` / `.workbuddy/` / `.idea/` / `node_modules/`
- 把 `e2e-smoke.sh` 存成 CRLF（`core.autocrlf=false` 已设，保持）
- 未建 ADR 就变更分层依赖或模型通道 `@Primary` 归属

---

## 5. 编码约定要点（CODING_STANDARDS.md）

- 语言/框架：Java 21 record 优先、Spring Boot 4.0.8、Maven 多模块
- 命名后缀：`XxxGateway`（模型通道）/ `XxxService`（领域服务）/ `XxxAgent`（编排角色）/ `XxxResult`（结果）/ `XxxController`（入口）
- 错误路径：可预期降级走 `AgentReply.degraded()`（参照 `DefaultAgentRuntime`），参数非法抛 `IllegalArgumentException`（参照 `TaskRunner`），禁止吞异常
- 日志：必须带 `TraceContext` 的 traceId；禁止打印手机号、token、密钥（脱敏规则见 `DefaultMasker`）
- 测试：新增类必须有对应 `XxxTest`；判分类测试用可控 Stub 注入不同文本，禁止依赖 Mock 固定串
- 提交格式：`<type>: <中文简述>`，type 取 feat / fix / test / docs / refactor / chore

---

## 6. ADR 清单（docs/adr/，一条一文件）

| 编号 | 决策 | 依据（已发生的事实） |
| --- | --- | --- |
| 0001 | P3 同进程串行扇出，上限 3，不引入 A2A / 真并发 | `SupervisorAgent.java:10-11,16,32-34`；`TraceContext` ThreadLocal 透传未解 |
| 0002 | 默认 Mock 模型通道，本地零外部依赖可跑 | `application.yml:8-9` profiles.active=local；`MockRawModelGateway` |
| 0003 | 任务包 JSON 直传，不落 SessionStore | `TaskController.java:17` 注释；可回放、与会话解耦 |
| 0004 | 虚拟线程启用 | `application.yml:16-18` |
| 0005 | 审计仅日志未落库（P0 边界） | `ARCHITECTURE.md` 技术债表；README"尚未实现" |
| 0006 | `.workbuddy/` 不入库；推送保留远程历史不 force push | `.gitignore`；本轮 `reset --soft origin/main` 叠加提交 |
| 0007 | 采用 ADR 模板（状态/背景/决策/后果/备选） | 本次方案 |

---

## 7. P0 / P1 拆解

| 优先级 | 内容 | 理由 |
| --- | --- | --- |
| **P0-1** | `AGENTS.md`（含任务协作协议 + 同步义务 + 验收命令 + 禁区） | 最高价值：AI 接手第一读，一处定规则 |
| **P0-2** | `docs/adr/` + 0001/0002/0003 + 0007 模板 | 固化三个最影响改动方向的决策，止住"聊天记录找依据" |
| **P0-3** | `CODING_STANDARDS.md` | `ARCHITECTURE.md:164` 已列为治理缺口 |
| **P1-1** | `CONTRIBUTING.md` + 两轴 review 法 | git 协作刚起步，流程跑一轮后再固化更准 |
| **P1-2** | ADR 0004/0005/0006 | 非阻塞，可随对应改动补 |
| **P1-3** | `README.md` 增加"协作约定"入口链接，指向 AGENTS.md | 需等 AGENTS.md 稳定后再挂链接，避免两份入口打架 |

---

## 8. 可验证检查点

1. **盲测**：给一个新 AI 只看 `AGENTS.md`，能在 5 分钟内答出"改 P3 判分要动哪些文件、跑什么验收、哪些文件不能碰"。
2. **红线覆盖**：三个已核实硬问题（身份伪造 / 状态竞态 / 模型无超时）在 `AGENTS.md` 禁区中有明确落点，不会被后续 AI 误当普通 bug 随手改。
3. **文档一致性**：`AGENTS.md` 的依赖方向、接口清单、配置默认值与 `ARCHITECTURE.md` / `README.md` 无冲突；有冲突处以源码为准并在 ADR 标注。
4. **零代码改动**：落地前后 `git diff --stat` 只出现新增的 md 文件，无 `.java` / `.yml` / `pom.xml` 变化。
5. **基线不破**：落地后 `mvn -q test` 仍 EXIT=0；`git status -sb` 无意外文件。

---

## 9. 风险与回退

| 风险 | 缓解 |
| --- | --- |
| AGENTS.md 写成第二个 README，两份打架 | 只写契约/红线/流程，事实描述一律"详见 ARCHITECTURE.md"；设盲测检查点 1 验证 |
| 文档与代码漂移（代码一直在变） | §4.5 同步义务表 + 每次改动验收时核对；ADR 记录"当时为何如此" |
| 约定太重，AI 绕过不看 | 控制在单文件 200 行内，验收命令可直接复制执行 |
| 与既有四份文档口径冲突 | 落地前逐份 diff；冲突处改 AGENTS.md 服从源码，不改既有文档 |

**回退**：全部为新增文件，出问题直接删除 `AGENTS.md`、`CODING_STANDARDS.md`、`CONTRIBUTING.md`、`docs/adr/` 即回到当前状态；无代码/配置/git 历史改动，无迁移成本。

---

## 10. 待你确认

1. **P0 范围**：按上表 P0-1~3 落地（AGENTS + ADR + CODING_STANDARDS），P1 三项留后续？
2. **AGENTS.md 语言**：中文为主（与现有文档一致）还是中英双语？
3. **是否挂接 WorkBuddy 任务清单**：§4.4 的任务流转只在文档里约定，还是每次协作实际用任务清单工具跟踪状态？
4. **是否同时补 `.workbuddy/memory/MEMORY.md`**：把本项目长期约定也写一份给工作记忆（本项目专用，不上 GitHub）？

确认后我按 P0 顺序落地，逐份给你验收结果。
