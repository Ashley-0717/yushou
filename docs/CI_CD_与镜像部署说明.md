# CI/CD 与镜像部署说明（ghcr.io + 半自动）

> 2026-12-26 引入。目标：发版从「本地构建 + 手工传包 + 手工替换」变为
> 「合并 master 自动出镜像 → A 机一条命令切换（带健康检查与自动回滚）」。
> 触发方式为**半自动**：GitHub Actions 只负责测试与构建推送镜像；部署由管理员在 A 机执行 `deploy.sh`，**不把 SSH 私钥放进 GitHub**。

## 1. 流水线总览

```
PR → dev / master：后端 mvn test + 前端 npm build（+ 构建镜像验证，不推送）
merge / push master：测试 → 构建并推送 ghcr.io 镜像（tag = git 完整 SHA + latest）
A 机：bash /opt/yushou/deploy.sh <git-sha>   （拉镜像 → 切 api → 健康检查 → 切 web）
```

- 工作流文件：`.github/workflows/ci.yml`
- 镜像地址（仓库私有，镜像默认私有）：
  - `ghcr.io/ashley-0717/yushou-api:<git-sha>`
  - `ghcr.io/ashley-0717/yushou-web:<git-sha>`
- 构建文件：`server/Dockerfile`（maven → eclipse-temurin:21-jre，内置 jar）、`web/Dockerfile`（node:22 → nginx:1.27-alpine，内置 dist 与 `deploy/server/nginx.conf`），构建上下文均为仓库根目录（见 `.dockerignore`）。
- 权限：workflow 内 `permissions: packages: write`，用内置 `GITHUB_TOKEN` 登录 ghcr.io 推送，**无需额外 Secrets**。
- 触发限制：只有 `refs/heads/master` 的非 PR 运行才 `push` 镜像；PR 运行只做构建校验（不推送）。

## 2. A 机一次性迁移（从 jar/静态目录模式切到镜像模式）

> 现网（2026-12-26 09:50 前）为：api 镜像 `eclipse-temurin:21-jre` + 挂载 `app.jar`；web 镜像 `nginx:1.27-alpine` + 挂载 `web/`。迁移前先备份，出问题可按第 6 节回退。

前置：A 机可访问 `ghcr.io`（已实测可达）；准备一个只读 GitHub PAT（classic 勾 `read:packages`，或 fine-grained 仅 packages read）。

```bash
# 0) 在 A 机登录 GHCR（PAT 只读，交互输入或 --password-stdin，不要写进脚本/仓库）
docker login ghcr.io -u <github-username>

# 1) 备份现网（compose / nginx / web / app.jar 保留原位也可作回退）
cd /opt/yushou
TS=$(date +%Y%m%d-%H%M%S)
mkdir -p backup-ci-$TS && cp -a docker-compose.yml .env nginx.conf backup-ci-$TS/

# 2) 替换为镜像模式 compose（来源：仓库 deploy/server/docker-compose.yml，与现网环境变量一致，仅改为镜像 + 去掉 jar/web 挂载）
#    并同步 nginx.conf（仓库 deploy/server/nginx.conf 已对齐 A 机现网版本）
# 3) 安装发布脚本
#    deploy.sh chmod 700；APP_DIR 默认 /opt/yushou

# 4) .env 增加 IMAGE_TAG（deploy.sh 首次发布会自动写入，也可手动填当前 master sha）
# 5) 首次发布到当前 master 对应的镜像 tag
bash /opt/yushou/deploy.sh <master-git-sha>
bash /opt/yushou/deploy.sh status
```

迁移注意：
- 镜像模式 compose 不再需要 `/opt/yushou/app.jar` 与 `/opt/yushou/web/`（保留原位可用于回退，不影响运行）。
- `IMAGE_TAG` 是**完整 40 位 git SHA**；`latest` 仅作人工兜底，生产固定用 SHA。
- 首次切换会重建 `yushou-api` 与 `yushou-web` 两个容器（约 1 分钟中断窗口），建议避开使用高峰；因 api 容器重建后容器 IP 会变，`deploy.sh` 每次都会按 **api → web** 顺序重建（nginx 的 `proxy_pass http://api:8080` 在启动时解析 IP）。

## 3. 日常发布与回滚

```bash
# 发布（管理员 SSH 到 A 机；<sha> 为 master 最新提交完整 SHA，Actions 已推送镜像）
bash /opt/yushou/deploy.sh <sha>

# 状态
bash /opt/yushou/deploy.sh status

# 回滚到上一次成功发布的版本（可再次 rollback 反向切回）
bash /opt/yushou/deploy.sh rollback
```

`deploy.sh` 行为：
1. 备份 `.env` 为 `.env.bak.deploy-<时间>`，写入 `IMAGE_TAG=<sha>`；
2. `docker compose pull api web`（拉取失败直接退出，不动现网）；
3. 重建 api → 用容器 IP 轮询 `http://<api-ip>:8080/api/health`（默认最多 180s，出现 `"status":"UP"` 视为通过）；
4. 重建 web → 轮询 `http://127.0.0.1/api/health`；
5. 任一步失败自动切回旧 tag 并重建（同样先 api 后 web），脚本返回非 0；成功则记录 `.deployed_tag` 与 `.deployed_prev_tag`；
6. 日志输出到 `/opt/yushou/deploy.log`（不含任何密钥）。

## 4. 回退到旧 jar 模式（应急）

镜像模式出问题时，可先尝试 `deploy.sh rollback`；若需完全退回迁移前：

```bash
cd /opt/yushou
# 关闭当前容器并恢复迁移前备份的 docker-compose.yml（jar + 静态目录模式）
docker compose down
cp -a backup-ci-<TS>/docker-compose.yml ./docker-compose.yml
cp -a backup-ci-<TS>/nginx.conf ./nginx.conf
docker compose up -d
curl -s http://127.0.0.1/api/health
```

旧 `app.jar`、`web/` 目录若已被清理则需从对应版本重新取（本次迁移不删除它们）。

## 5. 权限与安全

- GitHub Actions 只推镜像，不持有 A 机 SSH；A 机部署凭据只有管理员本地 SSH 密钥。
- ghcr.io 登录凭据保存在 A 机 `/root/.docker/config.json`，使用**只读** PAT（`read:packages`），不要用带 repo 写权限的 token。
- 仓库私有 → 镜像默认私有（仅 `Ashley-0717` 账号及授权协作者可拉取）。
- Actions 免费额度：私有仓库每月 2000 分钟；本流水线一次约 6~10 分钟（后端测试 3~5 + 前端 1~2 + 镜像构建 2~3），首次冷缓存会更久。
- `.env` 仍只在 A 机（600），不进仓库、不进镜像；`.dockerignore` 已排除 `.env`、`target`、`node_modules`。

## 6. 后续可选项

- **A 机自动 pull（全自动但不开 SSH）**：systemd timer 定时检查 `ghcr.io/.../yushou-api:latest` digest 变化后调用 `deploy.sh <sha>`，需要时再加。
- **阿里云 ACR 切换**：若 ghcr 拉取慢/波动，建 ACR 个人版（杭州，同地域拉取快），改 workflow 推送地址与 A 机 `docker login`，`deploy.sh` 不变（compose 支持 `API_IMAGE/WEB_IMAGE` 覆盖）。
- **HK 静态前端收敛**：当前公网静态仍由 HK `yushou-web` 提供，每次前端更新需 HK、A 同步；后续可让 HK nginx 只反代到 A（静态由 A 提供），或把 `web` 镜像化后 HK 侧 `docker pull`。

## 7. 故障排查

| 现象 | 排查 |
|---|---|
| `docker compose pull` 报 `unauthorized` / `denied` | A 机 `docker login ghcr.io` 过期或 PAT 无 `read:packages`；检查 `/root/.docker/config.json` |
| Actions `images` job 推送 403 | 仓库 Settings → Actions 是否允许 `GITHUB_TOKEN` 写 packages；workflow 已有 `packages: write` |
| 发布时 api 健康检查超时 | `docker logs yushou-api --since 5m`；常见为 `.env` 配置缺失或启动报错；脚本已自动回滚旧 tag |
| web 返回 502 但 api 正常 | nginx 解析的 api IP 过期，确认 deploy.sh 已重建 web；或手工 `docker compose up -d --force-recreate web` |
| 想确认线上版本 | `deploy.sh status`（`docker ps` 的 image tag 即 git sha）；公网前端指纹看首页引用的 `index-*.js` |
