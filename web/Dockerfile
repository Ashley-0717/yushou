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
# nginx 配置以内置的 deploy/server/nginx.conf 为唯一来源（A 机 compose 已不挂载宿主机 nginx.conf）
COPY deploy/server/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist/ /usr/share/nginx/html/
EXPOSE 80
