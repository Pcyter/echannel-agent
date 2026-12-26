# Spec Delta

## MODIFIED Requirements

### Requirement: 项目条款须锚定可核对的代码事实

凡描述本项目技术栈、模块边界、既有约定的条款，SHALL 在条款后给出可核对的出处（类名/文件路径/配置项/实测统计）。规约 MUST NOT 写入与代码事实冲突的规则；"允许但有约束"的项（Lombok 注解体系、`@Data` 继承限制）与"不适用"的项（`serialVersionUID` 用于 record、Feign 契约、Fastjson 禁令）MUST 分别标注，不得混为一类，也不得留白让读者自行猜测。

#### Scenario: 栈事实有出处

- **WHEN** 读者读到"可变 POJO 可用 Lombok `@Getter`/`@Setter`，继承类禁 `@Data`"
- **THEN** 条款给出核对依据（存量 `import lombok` 实测 0 处、规则源自阿里手册与 `echannel-cloud` 规约 v2.0 第 8.2 节），并注明本项目当前未引入该依赖

#### Scenario: 不照搬不存在的技术

- **WHEN** 从同集团其他项目的规约迁入"`serialVersionUID` 必须显式声明"或"Feign 接口必须带版本号"
- **THEN** 该条不得以【强制】形式出现在本规约，须替换为本项目等价约束（如 record 无此字段、服务间走 A2A）或明确标注不适用

#### Scenario: 允许项不被误当禁用

- **WHEN** 评审人看到新代码使用 `@Slf4j`
- **THEN** 不得以"本项目禁用 Lombok"为由判为阻断，只按 A2-2 的三条硬约束检查（继承类是否用 `@Data`、`@EqualsAndHashCode` 是否 `callSuper = true`、可序列化类是否声明 `serialVersionUID`）
