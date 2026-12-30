# 多阶段构建
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

COPY pom.xml .
COPY echannel-agent-common/pom.xml echannel-agent-common/
COPY echannel-agent-core/pom.xml echannel-agent-core/
COPY echannel-agent-app/pom.xml echannel-agent-app/
COPY echannel-agent-runtime/pom.xml echannel-agent-runtime/
COPY echannel-agent-graph/pom.xml echannel-agent-graph/
COPY echannel-agent-rdmp/pom.xml echannel-agent-rdmp/
COPY echannel-agent-gateway/pom.xml echannel-agent-gateway/
RUN mvn -q -B -DskipTests dependency:go-offline

COPY . .
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
ENV TZ=Asia/Shanghai
COPY --from=build /build/echannel-agent-app/target/echannel-agent.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
