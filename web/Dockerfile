# syntax=docker/dockerfile:1
# 御助手 Web 镜像：构建上下文为仓库根目录（见 .github/workflows/ci.yml）

# ---- 构建阶段 ----
FROM node:22-alpine AS build
WORKDIR /app
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY web/ ./
RUN npm run build

# ---- 运行阶段 ----
FROM nginx:1.27-alpine
# 镜像内置一份 nginx 配置作为默认；A 机 compose 仍可挂载 /opt/yushou/nginx.conf 覆盖（内容与仓库 deploy/server/nginx.conf 一致）
COPY deploy/server/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist/ /usr/share/nginx/html/
EXPOSE 80
