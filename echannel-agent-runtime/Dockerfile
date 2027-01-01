# syntax=docker/dockerfile:1

# ---------- 构建阶段：Maven reactor 全量打包（构建上下文必须为仓库根） ----------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# 先复制全部 pom，利用依赖下载缓存
COPY pom.xml ./
COPY echannel-agent-common/pom.xml echannel-agent-common/
COPY echannel-agent-core/pom.xml echannel-agent-core/
COPY echannel-agent-app/pom.xml echannel-agent-app/
COPY echannel-agent-rdmp/pom.xml echannel-agent-rdmp/
COPY echannel-agent-gateway/pom.xml echannel-agent-gateway/
COPY echannel-agent-graph/pom.xml echannel-agent-graph/
COPY echannel-agent-runtime/pom.xml echannel-agent-runtime/
RUN --mount=type=cache,target=/root/.m2/repository \
    --mount=type=secret,id=maven_settings,target=/root/.m2/settings.xml,required=false \
    mvn -q -B -DskipTests -pl echannel-agent-runtime -am dependency:go-offline

COPY . .
RUN --mount=type=cache,target=/root/.m2/repository \
    --mount=type=secret,id=maven_settings,target=/root/.m2/settings.xml,required=false \
    mvn -q -B -DskipTests -pl echannel-agent-runtime -am package

# ---------- 运行阶段 ----------
FROM eclipse-temurin:21-jre-jammy
WORKDIR /app

ENV TZ=Asia/Shanghai \
    JAVA_OPTS="-XX:MaxRAMPercentage=75"

# 默认不安装 docker CLI：宿主沙箱由 docker-compose.sandbox.yml 覆盖启用
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl tzdata \
    && ln -snf /usr/share/zoneinfo/$TZ /etc/localtime && echo $TZ > /etc/timezone \
    && groupadd --system --gid 10001 app \
    && useradd --system --uid 10001 --gid app --home-dir /app app \
    && mkdir -p /app/logs /app/data/a2a-tasks /app/data/workspace \
    && chown -R app:app /app \
    && rm -rf /var/lib/apt/lists/*

COPY --from=build --chown=app:app \
     /build/echannel-agent-runtime/target/echannel-agent-runtime-exec.jar /app/app.jar

USER app
EXPOSE 8082

HEALTHCHECK --interval=10s --timeout=3s --start-period=60s --retries=12 \
    CMD curl -fsS http://localhost:8082/actuator/health || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
