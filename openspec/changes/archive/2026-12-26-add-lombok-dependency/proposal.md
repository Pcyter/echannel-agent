# Proposal: 全模块引入 Lombok 依赖

## Why

规约 v1.0.1 已把 Lombok 从"禁用"改为"允许 + 三条硬约束"，但仓库里没有一个模块声明过该依赖（全仓 `import lombok` 仍为 0 处）。要真按新规约写 `@Getter`/`@Slf4j`，每个模块都得自己加依赖、自己挑版本，版本一散就会出现在同一构建里混用两三个 lombok 版本的情况。

本次只解决"能力与版本统一"：把 Lombok 作为编译期依赖加到父 pom，9 个 Java 模块一次到位。

## What Changes

- 父 `pom.xml` 增 `lombok.version` 属性（1.18.46）、`dependencyManagement` 条目（含 scope=provided）与 `<dependencies>` 中的 lombok 声明，9 个 Java 模块自动继承。
- 父 `pom.xml` 的 `pluginManagement` 给 `spring-boot-maven-plugin` 加 `<excludes>` 排除 lombok：实测仅靠 provided 不够，repackage 仍会把它打进 `BOOT-INF/lib`。
- 不改任何 Java 代码：不批量加 `@Getter`/`@Slf4j`，不迁移存量 21 处 `LoggerFactory`（规约 A6-4 明确"存量不强制改造"）。
- 验证：`mvn -o -llr -s conf/settings-dev.xml -Dmaven.test.skip=true clean package` 全绿；5 个可执行 jar 的 `BOOT-INF/lib` 无 lombok；`dependency:tree` 显示 `lombok:1.18.46:provided`。

## Capabilities

无规格变更：本次仅依赖清单与构建配置调整，不改变任何可观测行为，`.openspec.yaml` 设 `skip_specs: true`。

## Impact

- 构建：父 `pom.xml`；全部 9 个模块的编译/测试 classpath（provided，运行期 classpath 不含，可执行 jar 经 `excludes` 也不含）。
- 代码与接口：无。
- 风险控制：依赖清单属规约 P6-3"人工确认范围"，已由用户明确选择"全模块引入"授权本次改动。
