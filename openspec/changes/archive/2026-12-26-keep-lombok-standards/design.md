# Design

## Context

v1.0.0 的 A2-2 是"禁 Lombok"，理由是实测 0 处引用——这是现状而非技术判断。本次按用户决定改为"允许但约束"，只改规约与主规格，不动代码。相关事实：全仓 `import lombok` 0 处、显式 `LoggerFactory` 声明 21 处、DTO 为 `record`（`controller/ApiResponse`、`*Dtos`）、实体是普通类（`ReqRequirement` 手写 getter/setter、`@Column(version = true)`）。

## Goals / Non-Goals

**Goals**

- 用 Lombok 时有三条可判定的硬约束，评审能直接引用；不用时不产生任何负担。
- 不制造"存量违规"：现有 21 处 `LoggerFactory` 不因新政变成阻断项。

**Non-Goals**

- 不新增 Lombok 依赖到任何 `pom.xml`（属人工确认范围，P6-3），不给全仓批量加注解。
- 不改 `record` 的使用场景，不改实体结构。

## Decisions

### D1 允许而非强制，存量不迁移

规约只约束"用的时候怎么写"，不要求"必须用"。存量 0 处引用，没有迁移成本；21 处显式 `LoggerFactory` 保留，新代码优先 `@Slf4j`。理由：强制迁移是纯改写、无行为收益，且会把一次政策调整变成一轮全仓改动。

### D2 `record` 与 Lombok 分工

- 不可变契约（`ApiResponse`、`*Dtos`、配置 `record`）继续用 `record`，Lombok 不介入。
- 可变实体与需要 setter 的载体（`entity/*`）可用 `@Getter`/`@Setter`/`@Builder`。

### D3 三条硬约束的来源

`继承类禁 @Data`、`@EqualsAndHashCode(callSuper = true)`、统一 `@Slf4j` 三条来自 `echannel-cloud` 规约 v2.0 §8.2（其基线为阿里手册）：`@Data` 生成的 `equals`/`hashCode` 不含父类字段，继承场景会静默错判。本次只搬这三条，不搬 `serialVersionUID` 强制（本项目 DTO 是 record，无该字段）。

### D4 日志双风格并存的口径

新代码 `@Slf4j`，存量 `LoggerFactory` 不动。为免评审误判，主规格新增一条场景："用 `@Slf4j` 不得被判为阻断"，只按三条硬约束检查。这属"以代码事实为准"的落地，不是放宽标准。

### D5 主规格用 MODIFIED 整块搬运

新增场景必须随要求整块写进 delta（含原有两个场景），否则归档时会把旧场景冲掉。delta 里保留原"栈事实有出处""不照搬不存在的技术"两个场景的修订版，再加"允许项不被误当禁用"。

## Risks / Trade-offs

| 风险 | 缓解 |
| --- | --- |
| 有人据此给所有模块加 Lombok 依赖 | 依赖改动属 P6-3 人工确认；规约不主动要求引入 |
| `@Data` 与 `@Builder` 混用导致默认值丢失 | A2-2 附一句"`@Builder` 搭配 `@NoArgsConstructor/@AllArgsConstructor` 时注意默认值"，评审按此提示 |
| 两种日志风格长期并存 | 以"新代码 `@Slf4j`"收敛，不做批量替换；如后续要统一，另开变更 |
