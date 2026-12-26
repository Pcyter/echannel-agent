# Tasks

> 本机构建命令基线（离线，本地仓库在 `E:\dev\apache-maven-3.8.2\Repositories`）：
> `mvn -o -llr -s E:\dev\apache-maven-3.8.2\conf\settings-dev.xml ...`

## 1. 父 pom 声明

- [x] 1.1 `pom.xml` 增 `<lombok.version>1.18.46</lombok.version>` 属性，`dependencyManagement` 增 `org.projectlombok:lombok`（含 version 与 scope=provided）。验证：`mvn ... -pl echannel-agent-core dependency:tree -Dincludes=org.projectlombok:lombok` 输出 `lombok:jar:1.18.46:provided`
- [x] 1.2 `pom.xml` 增 `<dependencies>` 段：`org.projectlombok:lombok`（scope 继承 DM 的 provided）。验证：`echannel-agent-core`、`echannel-agent-rdmp`、`echannel-agent-graph` 三模块树中 lombok 均为 `provided`（rdmp 自身声明未写 scope，靠 DM 纠正，实测由 `compile` 变 `provided`）
- [x] 1.3 `pluginManagement` 的 `spring-boot-maven-plugin` 增 `<excludes>` 排除 `org.projectlombok:lombok`。验证：见 2.3

## 2. 构建验证

- [x] 2.1 `mvn -o -llr -s settings-dev.xml -Dmaven.test.skip=true clean package` 全 10 个 reactor 项 BUILD SUCCESS
- [x] 2.2 lombok 不进运行期 classpath：`dependency:list -DincludeScope=runtime` 无 lombok；`-DincludeScope=test` 有 lombok（provided 进测试 classpath，测试代码也能用）
- [x] 2.3 可执行 jar 不含 lombok：`jar tf` 检查 app / gateway / graph / rdmp / runtime 五个 jar 的 `BOOT-INF/lib`，均无 `lombok*.jar`。对照实验：去掉 `<excludes>` 重建，5 个 jar 全部出现 `BOOT-INF/lib/lombok-1.18.46.jar`，证明排除是必需的
- [x] 2.4 注解处理在本机 JDK 21 生效：用 lombok 1.18.46 编译一段 `@Getter`/`@Builder` 冒烟代码，运行输出 `getter=ok size=3`

## 3. 收尾

- [x] 3.1 `openspec validate add-lombok-dependency` 通过（`skip_specs: true`，0 delta）；提交为单个 commit（`pom.xml` + 变更目录），不夹带 rdmp 的他人未提交改动
- [x] 3.2 规约 `SKILL.md` 同步事实：A2-2 补"依赖由父 pom 统一提供、模块内不写版本"，差异说明里"本项目未引入该依赖"改为"已统一声明"，版本升 v1.0.2 并记变更日志（173 行 / 55 强制 / 11 推荐）
