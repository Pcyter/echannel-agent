# 多阶段构建
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

COPY pom.xml .
COPY echannel-agent-core/pom.xml echannel-agent-core/
COPY echannel-agent-model/pom.xml echannel-agent-model/
COPY echannel-agent-tools/pom.xml echannel-agent-tools/
COPY echannel-agent-app/pom.xml echannel-agent-app/
RUN mvn -q -B -DskipTests dependency:go-offline

COPY . .
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
ENV TZ=Asia/Shanghai
COPY --from=build /build/echannel-agent-app/target/echannel-agent.jar app.jar
EXPOSE 8081
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
