# Proposal: 统一使用 @Slf4j

## Why

规约里对日志声明有两套口径，互相打架：

- `A6-4`：新代码优先 `@Slf4j`，存量 `LoggerFactory` 不强制改造；
- 并行线新增的 `P8`：`【推荐】统一使用 @Slf4j，禁止手动声明 log 变量`。

同一份文档里"新代码优先"和"统一使用 / 禁止手动声明"是两种强度。团队已决定统一 `@Slf4j`，这里把口径收敛成一条【强制】，并给存量一个可执行的过渡规则，避免"强制"变成一次性大改。

## What Changes

- `A6-4` 改为【强制】统一 `@Slf4j`：禁 `LoggerFactory.getLogger(...)` 手写声明；存量 26 处不单开改写任务，**改动该文件时一并迁移**。原有"禁 `System.out`/`printStackTrace`、统一 SLF4J + `config/logback-common.xml`"保留。
- 删掉 `P8` 里与之重复且强度不同的那条【推荐】，P8 只留 Lombok 与序列化相关条款，日志声明归 A6-4。
- 版本升 v1.0.3，变更日志记一条。

## Capabilities

无规格变更：只改条款强度与措辞，主规格 7 条要求不动，`.openspec.yaml` 设 `skip_specs: true`。

## Impact

- 文档：`.claude/skills/dev-standards/SKILL.md`（升 v1.0.3）。
- 代码：本次不动。实测全仓 26 个类用 `LoggerFactory`（rdmp 7、graph 6、app 5、runtime 5、core 2、model 1），`@Slf4j` 为 0 处；按"改到才迁"的规则分批处理，其中 rdmp 的 7 处叠着并行工作线的未提交改动，必须避开。
