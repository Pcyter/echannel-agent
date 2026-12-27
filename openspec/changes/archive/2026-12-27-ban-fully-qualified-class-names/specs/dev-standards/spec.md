# Spec Delta

## ADDED Requirements

### Requirement: 类型引用一律经 import 引入

Java 源码（含测试）引用类型时 SHALL 只写简单类名，全限定名仅允许出现在 `import`/`package` 语句、Javadoc `{@link}` 与字符串/配置文本中。MUST NOT 在字段类型、泛型参数、局部变量、`new`、`catch`、方法签名、`implements`/`extends` 等类型位置写包路径。文件已 import 同一类型时，正文里的包路径限定同样判违反。

#### Scenario: 新代码用到 JDK 或框架类型

- **WHEN** 新写代码需要 `java.util.List`、`java.time.Duration`、`org.springframework.http.HttpMethod` 等类型
- **THEN** 在 import 区按字母序补 `import`，正文写 `List`、`Duration`、`HttpMethod`；评审不因"只出现一次"而允许正文写包路径

#### Scenario: 已 import 却仍写全限定

- **WHEN** 某文件 import 区已有该类型，正文却写成 `com.nxch.agent.core.runtime.Evidence` 或 `java.util.concurrent.locks.ReentrantLock`
- **THEN** 判为违反本条（冗余限定），要求删除包路径改简单名；不得以"与 import 指向同一类型"为由判为等价写法

#### Scenario: 嵌套类型按外层类导入

- **WHEN** 需要引用另一类的公开嵌套类型（如协议类里的 `RequirementAnalysis`）
- **THEN** 写成 `import <外层类全名>.<内层类型名>;` 后在正文用内层简单名，MUST NOT 在正文写 `<外层类全名>.<内层类型名>`

#### Scenario: 字符串与配置里的类型名不判违反

- **WHEN** 类名只出现在字符串或配置文本中，如断言消息、日志模板、`@ConditionalOnClass(name = "...")`、`Class.forName("...")`、JSON/XML 配置
- **THEN** 不判违反本条；但 MUST NOT 为规避 import 把正常类型引用改成字符串再反射取用

#### Scenario: 存量按本条归零

- **WHEN** 按本条复核全仓 Java 源码
- **THEN** 除已登记的冲突例外外，import 区以外的类型位置无全限定名命中（复核表达式：行首非 `import`/`package`、且包路径不在引号内），命中数 MUST 为 0

### Requirement: 同名冲突例外须留痕登记

同一文件同时使用两个不同包的同名类型时，SHALL 只对非主体一方保留全限定名，并在该行行尾注释说明冲突对象，同时登记进规约例外清单。MUST NOT 因一处冲突把整个文件改为全限定写法，MUST NOT 靠反射或字符串类名绕过本条。

#### Scenario: 真同名冲突

- **WHEN** 一个类既要实现 agentscope 的 `AgentTool`，又要以本项目的 `AgentTool` 作为字段类型
- **THEN** 允许其中一处保留全限定名，行尾注释 `// 与 com.nxch.agent.core.tool.AgentTool 同名`，并在规约例外清单登记该文件与位置

#### Scenario: 冲突不得扩散

- **WHEN** 文件内已有一处同名冲突例外
- **THEN** 同文件其余类型仍 MUST 用 import 后的简单名；评审不得以"本文件已有例外"为由放过新增的全限定名

#### Scenario: 不得用反射绕行

- **WHEN** 作者以"避免 import 冲突"为由改用 `Class.forName` 或字符串类型名完成正常依赖引用
- **THEN** 判为违反；冲突场景只允许"保留一处全限定名 + 注释 + 登记"这一种处理方式
