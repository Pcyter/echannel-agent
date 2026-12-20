# AI 多角色协作开发

本目录把「AI 多角色协作开发」落到本工程，核心思路：
**契约驱动、门禁前置、全程留痕** —— 把聊天式协作改成结构化交付。

## 目录

| 路径 | 用途 |
|---|---|
| `project.json` | 项目配置：名称、档位默认值、角色启用、构建命令、前端地址 |
| `roles/` | 四个角色的 BDI 契约（Opus / Sol / Terra / Luna），明确输入、输出、禁止行为 |
| `contracts/` | 任务卡 / ADR / 接口契约 / 验收标准模板 + 路径白名单 + 契约必填规则 |
| `gates/` | 四道可执行门禁（开工准入 / 契约完整性 / 路径白名单 / 四联追溯）+ 一键 runner + 看板生成器（纯 Python 标准库，无依赖） |
| `metrics/` | 指标基线表 |
| `failures/` | 失败模式与回退手册 |
| `tasks/` | 具体任务的四件套产物 + 追溯索引 |

## 四阶段流水线

```
阶段0 需求契约化 (Opus)  →  阶段1 实现 (Sol)  →  阶段2 验收取证 (Terra+Luna)  →  阶段3 终审交付 (Opus)
   任务卡/ADR/接口契约        commit + 自检报告      用例报告 + 截图基线            放行 / 打回
   [门禁: 契约评审]          [门禁: 扫描+契约校验]  [门禁: 用例全通过]             [门禁: 只审例外]
         ↑__________________ 不达标打回对应阶段 ___________________|

阶段0 与阶段1 之间有一道硬闸：check_ready.py（开工准入）。
**开工条件没做到，不允许开工** —— 该闸 FAIL 时不得写实现代码。
```

## 开工准入（硬闸，未过不得开工）

`.ai-collab/gates/check_ready.py <task-id>` 在授标 Sol 之前必跑，五项全过才放行：

| # | 检查项 | 判据 | 规则出处 |
|---|---|---|---|
| 1 | 契约完整 | 四件套齐全且 `check_contract.py` 通过 | roles/sol.md 开工条件 |
| 2 | 验收场景已评审留痕 | task.md 含「验收场景评审」记录（时间 + 评审人） | roles/terra.md 开工条件 |
| 3 | 变更半径显式 | allowed_paths 逐条列出，无 `**` 大范围通配 | roles/opus.md 划变更半径 |
| 4 | 分工已授标 | 分工表状态不得停留在「待授标」 | roles/opus.md 分活规则 |
| 5 | 基线可溯 | task.md 记录开工时 HEAD（基线 commit） | 便于区分本任务改动与存量改动 |

豁免：`allowed_paths` 中的 `.ai-collab/**` 协作产物、以及**本任务新建的模块目录**（在基线 commit 的树中不存在）允许整目录通配。

豁免其它项须在 task.md 决策日志写明（时间、豁免项、依据、决策人），不得事后补记。

## 强度档位（先判档，再决定走几步）

| 档 | 触发条件 | 走什么 | 跳过什么 |
|---|---|---|---|
| **S** | 单文件、≤50 行、纯 bugfix | 直接改 + `trace.json` 留一条记录 | 任务卡、Luna、看板 |
| **M** | 单模块、1–5 文件 | 任务卡 + acceptance.feature + `check_contract` + `check_paths` | Luna 取证、看板 |
| **L** | 跨模块 / 新功能 / 迁移 / 涉及资金与权限 | 全四角色 + 四道门禁 + 看板 | 无 |

默认档位见 `project.json` 的 `gate_profile`。判档由 Opus 决定，决定记入任务卡决策日志。

## 角色裁剪（按项目实际能力，别硬套）

- **无前端** → `roles.luna=false`，Luna 不启用；取证由 Terra 用接口响应 + 日志片段承担，`check_trace` 把缺截图降为 WARN。
- **无自动化测试框架** → Terra 产出人工验收清单，报告如实标注哪些是人工、哪些是静态校验，不伪造"单测通过"。
- **单人小项目** → Opus 与 Sol 可合并，Terra 的验收左移保留（它是本方法的核心，不能省）。

## 怎么跑一个任务

```bash
# 1. Opus 复制模板建任务（四件套）
cp .ai-collab/contracts/task.template.md          .ai-collab/tasks/TASK-<日期>-<业务>/task.md
cp .ai-collab/contracts/adr.template.md           .ai-collab/tasks/TASK-<日期>-<业务>/adr.md
cp .ai-collab/contracts/api-contract.template.md  .ai-collab/tasks/TASK-<日期>-<业务>/api-contract.md
cp .ai-collab/contracts/acceptance.template.feature .ai-collab/tasks/TASK-<日期>-<业务>/acceptance.feature
#   再补 trace.json 与 screenshots/ 目录

# 2. 关卡前：契约是否完整
python .ai-collab/gates/check_contract.py <task-id>

# 2.5 硬闸：开工准入（没过不许开工，见「开工准入」章节）
python .ai-collab/gates/check_ready.py <task-id>

# 3. Sol 按契约实现（改哪些文件由 task.md 的 allowed_paths 定）
# 4. 关卡中：是否越界改文件
python .ai-collab/gates/check_paths.py <task-id>

# 5. Terra 跑用例、Luna 走查取证，产出证据
# 6. 关卡后：追溯链是否齐全
python .ai-collab/gates/check_trace.py <task-id>

# 一键跑全部门禁（末尾自动重生成看板）
python .ai-collab/gates/run_all.py <task-id>
```

## 门禁输出约定

- 每个门禁输出 `PASS` / `FAIL` / `WARN`，并逐条打印原因
- 退出码：0=PASS，1=FAIL，2=参数/环境问题
- FAIL 必须修完才能进下一阶段；WARN 需人工确认后记录到 `task.md` 的决策日志

## 看板

`gen_dashboard.py` 从任务卡与 `trace.json` 自动生成 `dashboard.html`（阶段进度 + 门禁红绿灯 + 角色分工 + 产物链接）。

- **生成器入库，产物不入库**（`dashboard.html` 已在本目录 `.gitignore` 中）
- 数据零手抄；无法判定的状态显示"未声明"，宁可未知不误判
- 生成器故障只 WARN，不影响门禁判定

## 与工程现状的关系

- 验收标准以可执行场景（Given-When-Then）+ 项目声明的构建检查 + 取证构成；
  门禁校验的是**验收产物是否齐全**，不伪造"自动化测试通过"。
- 脚手架位于 git 根 `.ai-collab`，所有白名单与任务卡路径均相对 git 根。
- 指标阈值先跑 2 周基线再锁定，见 `metrics/baseline.csv`。
