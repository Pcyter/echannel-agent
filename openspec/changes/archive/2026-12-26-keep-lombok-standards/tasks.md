# Tasks

## 1. 规约正文（v1.0.1）

- [x] 1.1 A2-1 改为分工表述：不可变契约用 `record`；可变 POJO 可用 Lombok `@Getter`/`@Setter`/`@Builder`。验证：条款不再出现"禁 Lombok"或"零 Lombok"
- [x] 1.2 A2-2 重写为"允许 Lombok + 三条硬约束"：继承类禁 `@Data`；继承场景 `@EqualsAndHashCode(callSuper = true)`；可序列化类显式 `serialVersionUID`；并注明 `@Builder` 与构造器注解混用时注意默认值。验证：三条约束各自可用 grep 判定（`extends` 类上出现 `@Data`、缺 `callSuper`）
- [x] 1.3 A6 日志条款：新代码优先 `@Slf4j`，存量 `LoggerFactory` 不强制改造。验证：与全仓 21 处显式 `LoggerFactory` 现状不冲突（不得把存量判为违规）
- [x] 1.4 "与 echannel-cloud 规约的差异"：Lombok 从"删除"移入"保留"，注明来源与三条例外。验证：该小节不再把 Lombok 列为"勿补回"
- [x] 1.5 头部元数据与变更日志升 v1.0.1 并记一条（触发原因：用户要求保留 Lombok）。验证：frontmatter `version: "1.0.1"` 与变更日志最新条目一致

## 2. 校验与提交

- [x] 2.1 条款计数复核：全文 ≤220 行、【强制】≤55 条。验证：脚本统计结果贴入提交说明
- [x] 2.2 `openspec validate keep-lombok-standards` 与 `openspec validate --specs` 均通过；提交为单个文档 commit（`SKILL.md` + 变更目录）。验证：`git show --stat` 无 `.java`/`pom.xml` 变更
