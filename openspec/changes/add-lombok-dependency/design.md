# Design

## Context

父 `pom.xml` 为 `packaging=pom`，已有 `dependencyManagement`（Boot 4.2.1 / Cloud 2026.0.1 / Spring AI 2.1.1 / AgentScope 2.0.5 / Jackson 2.21.8）与 `pluginManagement`（compiler 3.15.0，仅设 `release` 与 `parameters`）。9 个 Java 模块：config、core、model、tools、app、rdmp、gateway、graph、runtime。本机 Maven 3.8.2 + JDK 21.0.4，实际本地仓库为 `E:\dev\apache-maven-3.8.2\Repositories`（`conf/settings-dev.xml` 指定，非默认 `~/.m2/repository`），其中已有 `org.projectlombok:lombok:1.18.46`。

## Goals / Non-Goals

**Goals**：一处声明、全模块可用；版本唯一；可执行 jar 不含编译期工具。

**Non-Goals**：不改代码、不配 `annotationProcessorPaths`、不迁移日志写法。

## Decisions

### D1 放父 pom 的 `<dependencies>`，scope=provided

子模块自动继承，新增模块零配置；`provided` 只进编译与测试 classpath，不传导给依赖本项目的下游。逐模块加依赖会让 9 处重复且容易漏。

### D2 版本取 1.18.46，并在 `dependencyManagement` 同声明 scope

本机仓库已缓存该版本（离线可构建），且支持 JDK 21。`dependencyManagement` 同时写 `<version>` 与 `<scope>provided</scope>`：子模块若自己再声明 lombok 且不写 scope（`echannel-agent-rdmp` 当前就是这样），也会继承 provided，而不会退化成 compile。

### D3 不配 `annotationProcessorPaths`

Maven 3.8 + javac 21 默认全量扫描 classpath 上的处理器，lombok 在 provided classpath 上即被加载（`javac` 会提示"classpath 上检测到注解处理器"）。配 `annotationProcessorPaths` 要求把所有处理器列全，否则会误关其他处理器。若将来出现"注解未生效"，再切该方式并显式列出 lombok。

### D4 用 `spring-boot-maven-plugin` 的 `excludes` 兜住打包

**实测结论**：仅靠 `provided` 不够。Spring Boot 4.2.1 的 `repackage` 会把 lombok 打进 `BOOT-INF/lib/lombok-1.18.46.jar`，5 个可执行 jar（app、gateway、graph、rdmp、runtime）全部中招。对照实验：去掉父 pom 的 lombok 直接依赖后，graph 依赖树里完全没有 lombok；加上后即使 scope=provided 也会被收进 jar。因此在父 `pluginManagement` 给 `spring-boot-maven-plugin` 加 `<excludes>` 排除 `org.projectlombok:lombok`，加回后 5 个 jar 全部干净。

### D5 不改代码

本次只给能力。批量加注解属于各需求自己的重构，且规约 A6-4 已定"存量 `LoggerFactory` 不强制改造"，避免一次性大面积改动带来的评审与回归成本。

## Risks / Trade-offs

| 风险 | 缓解 |
| --- | --- |
| 父 pom 声明会让所有模块都拿到 lombok | 只影响编译/测试 classpath，运行期不可见；有团队约定约束用法（规约 A2-2 三条硬约束） |
| repackage 默认把 lombok 打进 jar | 已在 `pluginManagement` 配置 `excludes`，实测 5 个可执行 jar 均不含 lombok |
| 离线构建对本地仓库敏感 | 本机构建需带 `-s conf/settings-dev.xml -llr`（本地仓库在 `E:\dev\...\Repositories`，且 `_remote.repositories` 标记与当前仓库 id 不一致时 `-llr` 才能离线解析） |
| JDK 升级后 lombok 版本不兼容 | 版本集中在 `lombok.version` 一处，升级只改一行 |
