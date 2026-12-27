# Design

## Context

动机见 `proposal.md`，行为约束见 `specs/dev-standards/spec.md`。这里只记录落地方式与取舍依据。

现状事实（本次实测，`grep` 口径：行首非 `import`/`package`，且包路径不在引号内）：

- 全仓 Java 源码 import 以外共有 117 处全限定名，主代码 15 文件 40 处、测试 25 文件 77 处。
- 按处理方式分：105 处属"该加 import 没加"，10 处属"已 import 同一类型却仍写包路径"（冗余限定），1 处属真同名冲突，1 处属字符串文本（`RequirementAnalysisParserTest:52` 断言消息里的 `java.lang.IllegalStateException`）。
- 真同名冲突只有 `AuthorizingAgentTool`：它实现 agentscope 的 `AgentTool`，同时以本项目 `com.nxch.agent.core.tool.AgentTool` 作为字段/构造参数类型。
- 嵌套类型使用点 6 处，全部是 `A2aProtocol.RequirementAnalysis`（`RequirementApprovalGraph` 3 处、`RequirementApprovalGraphTest` 3 处），且项目中不存在另一个同名类型，可安全改为 import 嵌套类型。
- 仓库未接入 Checkstyle/SpotBugs/PMD，也没有 CI 配置文件，判定只能靠 `grep` 复核 + 编译 + 测试，无法靠插件门禁。

## Goals / Non-Goals

**Goals:**

- 规约里出现一条能对单行代码做出"是/否"判断的条款（A1-4），并给出唯一例外与登记位置。
- 存量 117 处按三类处理完，全限定名归零（例外与字符串除外）。
- 替换方式保持字节级等价：同一类型、同一泛型参数、同一可见性，不借机做重构或重命名。

**Non-Goals:**

- 不改包名、不动模块边界、不动 bean 装配。
- 不动 `echannel-agent-web` 的 TS/Vue import 写法（本项目前端用相对路径与 `@/` 别名，属另一套约定）。
- 不引入静态检查插件或 CI 门禁；不重排既有 import 分组。
- 不处理 Javadoc `{@link}` 内的写法（本条已豁免）。

## Decisions

**1) 条款放 A1（命名与常量）作为 A1-4，不新开章节。**
A1-1 已管"类 `UpperCamelCase`、包全小写"，全限定名本质是"引用类型时怎么写名字"，同属命名与引用范畴；放 A3（集合与字符串）会把条款绑死在 `java.util.*` 这一小类上。替代方案"放 P 段"被否：P 段是本项目铁律（模块、守门、授权、契约），本条是语言级通用写法，不依赖本项目事实。

**2) 例外只保留"一处全限定名 + 行尾注释 + 例外清单登记"。**
Java 没有 import 别名，同名冲突在语言层面无解。三种处理对比：反射/字符串类名 → 破坏静态类型、IDE 跳转和编译期检查，且会把"写法问题"变成"行为问题"；重命名本项目 `AgentTool` → 波及工具注册与授权链路的多个调用点，超出本次范围；保留一处全限定名 → 成本最低、可判定、可登记。因此选第三种，并在规约例外清单写明 `AuthorizingAgentTool` 这一处及其冲突对象。

**3) 存量按依赖方向分批清理，每批单独编译。**
批次顺序：`core` → `model`/`runtime` → `graph`/`app` → `gateway`/`rdmp` → 测试。理由：补 import 最常见的翻车是"补完发现同文件已有同名 import"，一次改 40 个文件时编译错误会混在一起；按模块小批编译能在几十行范围内定位歧义。批次只决定提交/验证顺序，不改变最终一次性归零的目标。

**4) 新增 import 沿用文件现有分组，不重排。**
现有分组是"第三方（jackson/agentscope 等）→ 本项目 `com.nxch.agent.*` → jakarta/lombok/spring → `java.*`（含 `import static` 在末尾或就近）"。新补的 import 按此分组插入即可，避免为排序制造整文件 diff，让评审只看类型引用替换。

**5) 判定用 `grep` 表达式写进 tasks 的验收步骤，不做插件。**
表达式：`(?<![\w.])(java|javax|jakarta|com|org|io)\.[\w.]+[A-Z]\w*`，排除行首 `import`/`package` 与引号内命中。之所以不装 Checkstyle：仓库现有构建没有任何静态检查插件，为一条写法条款引入新构建依赖，收益小于维护成本；`grep` 归零 + 编译通过已足够判定。

## Risks / Trade-offs

- **[补 import 后同简单名歧义]** → 逐模块编译即暴露；实测全仓真冲突仅 1 处，其余命中都是"没 import"或"已 import 仍写全限定"，补 import 不会产生新歧义。
- **[大 diff 干扰评审]** → 按模块分批提交，每批只含"新增 import 行 + 类型引用改写"，无逻辑变更；提交说明带本变更名，便于逐批核对。
- **[测试里的断言字符串被误改]** → tasks 明确"引号内文本不动"，`RequirementAnalysisParserTest:52` 单独列出作为反例；验收时复核该行未变。
- **[把例外当通行证]** → 规约同时写"冲突不得扩散"场景：同文件其余类型仍须简单名；`AuthorizingAgentTool` 只保留 `implements` 那一处。
- **[条款与代码事实漂移]** → 例外清单若因重构消失（如将来拆出适配类），按"重复踩坑升级为条款"的反向流程在同一次变更内删除登记，避免规约留下无效例外。