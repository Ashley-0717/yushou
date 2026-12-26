# syntax=docker/dockerfile:1
# 御助手 API 镜像：构建上下文为仓库根目录（见 .github/workflows/ci.yml）

# ---- 构建阶段 ----
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY server/ ./
RUN mvn -B -ntp -Dmaven.test.skip=true package

# ---- 运行阶段 ----
FROM eclipse-temurin:21-jre
ENV TZ=Asia/Shanghai
WORKDIR /app

# 与现网保持一致：以 root 运行（/opt/yushou/data/files 挂载目录为 root 所有，local 存储回退需可写）
COPY --from=build /build/yushou-api/target/yushou-api-*.jar /app/app.jar

EXPOSE 8080
# 与切换前 compose 的 `java -Xms512m -Xmx1536m -jar app.jar` 等价
ENTRYPOINT ["java", "-Xms512m", "-Xmx1536m", "-jar", "/app/app.jar"]
