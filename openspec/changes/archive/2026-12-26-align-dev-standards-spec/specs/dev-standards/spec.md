# Spec Delta

## MODIFIED Requirements

### Requirement: 条款必须分档且可判定

规约的每条规则 SHALL 归入【强制】【推荐】【参考】之一，并带唯一编号（`A<章>-<序>`＝阿里基线、`P<域>-<序>`＝本项目铁律、`B<序>`＝技术选型边界，形如 `P2-3`、`B4`）。【强制】条款 MUST 能以"是/否"判定，MUST NOT 出现"尽量""注意""合理"等无法判定的表述；无档位的叙述性文字不得写在条款区。

#### Scenario: 评审引用到条

- **WHEN** 评审人指出某处直接 `new RestClient.builder().build()` 调用模型通道
- **THEN** 结论可写成"违反 P2-1（模型必须经 `GuardedModelGateway`）"，被评审人无需再读整篇文档即可定位要求

#### Scenario: 无法判定的规则不入条款

- **WHEN** 待写条款为"日志要写得清晰易懂"
- **THEN** 该句不得以【强制】形式落条款，须改写为可判定条件（如"每条业务日志 MUST 含 `traceId`、业务标识与结果"）或降为【参考】

#### Scenario: 三支编号齐全

- **WHEN** 读者按编号检索规约，依次查 `A6-4`、`P5-4`、`B4`
- **THEN** 三支都能命中：`A` 段为阿里基线、`P` 段为本项目铁律、`B` 段为技术选型边界；编号体系说明与正文实际使用的编号一致，不存在"文档用了某支编号却未在编号体系里声明"的情况

#### Scenario: B 段可被引用为"不做"的依据

- **WHEN** 有人提议引入注册中心或第二套 RPC 框架
- **THEN** 评审结论可直接引用 `B1`（服务间调用只用 A2A 与 MCP），无需另建文档解释为何不做

### Requirement: 项目条款须锚定可核对的代码事实

凡描述本项目技术栈、模块边界、既有约定的条款，SHALL 在条款后给出可核对的出处（类名/文件路径/配置项/实测统计）。规约 MUST NOT 写入与代码事实冲突的规则；"允许但有约束"的项（Lombok 注解体系、`@Data` 继承限制）与"不适用"的项（`serialVersionUID` 用于 record、声明式 RPC 客户端契约版本、Fastjson 禁令）MUST 分别标注，不得混为一类，也不得留白让读者自行猜测。

#### Scenario: 栈事实有出处

- **WHEN** 读者读到"可变 POJO 可用 Lombok `@Getter`/`@Setter`，继承类禁 `@Data`"
- **THEN** 条款给出可核对依据（父 `pom.xml` 的 `lombok.version=1.18.46`、`dependencyManagement` 中 `scope=provided`、`spring-boot-maven-plugin` 的 `excludes`，以及 A2-2 三条硬约束），并说明依赖由父 pom 统一提供、模块内不得再写版本

#### Scenario: 依赖引入状态随事实更新

- **WHEN** 依赖从"未引入"变为"已由父 pom 统一引入"（或反向变化）
- **THEN** 主规格中描述该依赖状态的表述 MUST 在同一次变更内同步，MUST NOT 保留"当前未引入"之类的过期结论

#### Scenario: 不照搬不存在的技术

- **WHEN** 从同集团其他项目的规约迁入"`serialVersionUID` 必须显式声明"或"声明式 RPC 客户端接口必须带版本号"
- **THEN** 该条不得以【强制】形式出现在本规约，须替换为本项目等价约束（如 record 无此字段、服务间走 A2A）或明确标注不适用

#### Scenario: 允许项不被误当禁用

- **WHEN** 评审人看到新代码使用 `@Slf4j`
- **THEN** 不得以"本项目禁用 Lombok"为由判为阻断：`@Slf4j` 是 A6-4 的强制口径，只按 A2-2 的三条硬约束检查（继承类是否用 `@Data`、`@EqualsAndHashCode` 是否 `callSuper = true`、可序列化类是否声明 `serialVersionUID`）
