# CI/CD 与镜像部署说明（ghcr.io 构建 → ghcr.nju.edu.cn 镜像站拉取 → 阿里云 ACR 可选备份）

> 2026-12-26 引入。目标：发版从「本地构建 + 手工传包 + 手工替换」变为
> 「合并 master 自动出镜像 → A 机自动切换（带健康检查与自动回滚）」。
> 触发方式为**自动 + 手动兜底**：GitHub Actions 测试并推送镜像后，`deploy` job 用一把**受限专用密钥** SSH 到 A 机触发 `deploy.sh`（见 4.1）；管理员仍可 SSH 到 A 机手动执行 `deploy.sh <sha>` / `rollback` / `status`。
>
> 镜像链路（2026-12-30 定稿）：**ghcr.io 始终推送**（构建产物，零配置）；**A 机从 `ghcr.nju.edu.cn` 第三方加速站拉取**（内容即 ghcr 镜像，digest 一致；干净首次拉取实测 api 18s / web 12s；A 机直连 ghcr.io 实测仅 0.07 MB/s 不可用）；**阿里云 ACR 个人版为可选备份源**（`acr-images` job 并行、10 分钟超时、`continue-on-error`，不在 `deploy` 关键路径上）。

## 1. 流水线总览

```
PR → dev / master：后端 mvn test + 前端 npm build（+ 构建镜像验证，不推送）
merge / push master：测试 → 构建并推送镜像（tag = git 完整 SHA + latest）
   ├─ images（ghcr.io/ashley-0717/yushou-api|yushou-web，始终推送，用 GITHUB_TOKEN）
   │        └─ deploy job（仅 push master，needs: [images]）：受限 SSH 触发 A 机 deploy.sh <git-sha>
   └─ acr-images（可选备份，配了 ACR Secrets 才推；timeout 10min + continue-on-error，不阻塞 deploy）
A 机：bash /opt/yushou/deploy.sh <git-sha>   （从 API_IMAGE/WEB_IMAGE 拉镜像 → 切 api → 健康检查 → 切 web；失败自动回滚）
```

- 工作流文件：`.github/workflows/ci.yml`
- 构建文件：`server/Dockerfile`（maven → eclipse-temurin:21-jre，内置 jar）、`web/Dockerfile`（node:22 → nginx:1.27-alpine，内置 dist 与 `deploy/server/nginx.conf`；**nginx 配置以镜像内置为唯一来源，compose 不挂载宿主机 `nginx.conf`**，见 4.2），构建上下文均为仓库根目录（见 `.dockerignore`）。
- 权限：ghcr 推送用 workflow 内置 `GITHUB_TOKEN`（`permissions: packages: write`），无需额外 Secrets；ACR 推送用仓库 Secrets（见第 2 节），未配置时自动跳过。
- 触发限制：只有 `refs/heads/master` 的非 PR 运行才 `push` 镜像；PR 运行只做构建校验（不推送）。
- A 机镜像来源由 `.env` 的 `API_IMAGE` / `WEB_IMAGE` 决定：缺省 `ghcr.io`；**现网指向 `ghcr.nju.edu.cn/ashley-0717/yushou-api|yushou-web`**；可切换为 ACR 地址兜底（见 2.4）。`deploy.sh` 与 compose 不变。

## 2. 阿里云 ACR（可选备份源，个人版免费）

> 2026-12-30 起 ACR 不再是主源：GitHub runner → 阿里云 ACR 跨境推送多次卡死（最长 30 分钟超时，见 §8），且 A 机已改从 `ghcr.nju.edu.cn` 拉取（实测 18s/12s）。ACR 保留为**可选备份**：`acr-images` job 并行推送、`timeout-minutes: 10`、`continue-on-error: true`，不阻塞 `deploy` 也不拖垮 run 结论；nju 不可用时把 `.env` 两行改回 ACR 即可兜底（见 2.4）。

个人版（公测）**免费**：拉取和上传镜像均不收费；限制为命名空间 3 个、公开仓库 300 个、拉取 QPS 不保障、无 SLA 承诺（官方定位个人开发者，不建议承载生产 SLA 要求）。本项目 2 个仓库、低频发版，完全够用。

### 2.1 控制台操作（一次性，约 10 分钟）

1. 阿里云控制台 → **容器镜像服务 ACR** → 个人实例 → 开通，地域选 **华东1（杭州）**（与 A 机 ECS 同地域）。
2. 个人实例 → **访问凭证**：设置**固定密码**；记下登录名（个人版为阿里云账号全名）。
3. 创建命名空间（如 `yushou`）。
4. 命名空间下创建两个仓库：`yushou-api`、`yushou-web`，仓库类型选**私有**。
5. 记下访问地址（**个人版新实例为实例专属域名**，在控制台「访问凭证」页或仓库详情「操作指南」里可直接复制）：
   - 公网：`crpi-<实例ID>.cn-hangzhou.personal.cr.aliyuncs.com`（**GitHub Actions 推送用这个**）
   - VPC：`crpi-<实例ID>-vpc.cn-hangzhou.personal.cr.aliyuncs.com`（**A 机同地域拉取用这个**）

   > 注意：老文档里的通配域名 `registry.cn-hangzhou.aliyuncs.com` / `registry-vpc.cn-hangzhou.aliyuncs.com` 不适用于新建的个人版实例，照抄会登录失败。本项目当前实例地址为 `crpi-rztza6b71qtlkkq5.cn-hangzhou.personal.cr.aliyuncs.com`（公网）与 `crpi-rztza6b71qtlkkq5-vpc.cn-hangzhou.personal.cr.aliyuncs.com`（VPC）。

### 2.2 配置 GitHub Secrets（仓库 Settings → Secrets and variables → Actions）

| Secret | 值 | 说明 |
|---|---|---|
| `ACR_REGISTRY` | `crpi-<实例ID>.cn-hangzhou.personal.cr.aliyuncs.com` | 个人版**公网**域名，不带命名空间、不带协议 |
| `ACR_NAMESPACE` | `<命名空间>` | 控制台创建的命名空间 |
| `ACR_USERNAME` | `<ACR 登录名>` | 个人版访问凭证里的登录名 |
| `ACR_PASSWORD` | `<固定密码>` | 个人版访问凭证里的固定密码 |

四项**全部**配置后，下一次 push master 的流水线会并行触发 `acr-images` job 推 ACR（`timeout-minutes: 10`、`continue-on-error: true`），日志里可看到 `Login to ACR` 与两个 `Build & push ... to ACR` 步骤；任一缺失则跳过 ACR，不影响 `images` 与 `deploy`。**`deploy` 只依赖 `images`（ghcr），不等 `acr-images`。**

### 2.3 A 机登录并切换（一次性，可随时回切）

```bash
# 1) 登录 VPC 域名（凭据存 /root/.docker/config.json，600）
docker login crpi-<实例ID>-vpc.cn-hangzhou.personal.cr.aliyuncs.com -u <ACR 登录名>
# 交互输入固定密码；不要写进脚本/仓库

# 2) 备份 .env 并写入 API_IMAGE / WEB_IMAGE（用编辑器修改，别整文件覆盖）
cp -a /opt/yushou/.env /opt/yushou/.env.bak.acr-$(date +%Y%m%d-%H%M%S)
# 在 /opt/yushou/.env 中加入：
#   API_IMAGE=crpi-<实例ID>-vpc.cn-hangzhou.personal.cr.aliyuncs.com/<命名空间>/yushou-api
#   WEB_IMAGE=crpi-<实例ID>-vpc.cn-hangzhou.personal.cr.aliyuncs.com/<命名空间>/yushou-web

# 3) 用已有镜像发布验证（同 docker load / 同 tag）
bash /opt/yushou/deploy.sh <master-git-sha>
bash /opt/yushou/deploy.sh status
docker inspect yushou-api --format '{{.Config.Image}}'   # 应显示 ACR 地址
```

注意：
- **docker login 的域名必须与 `API_IMAGE` 前缀完全一致**（VPC 域名与公网域名凭据分开存）。A 机与 ACR 同地域用 VPC 域名；若 VPC 域名不可达（非杭州 ECS / 网络不符），改用公网域名并相应 `docker login crpi-<实例ID>.cn-hangzhou.personal.cr.aliyuncs.com`。
- 回切 nju 镜像站：把 `.env` 的 `API_IMAGE` / `WEB_IMAGE` 改回 `ghcr.nju.edu.cn/ashley-0717/yushou-api|yushou-web`，再 `bash /opt/yushou/deploy.sh <sha>`（nju 无需 `docker login`）。

### 2.4 镜像源切换速查（2026-12-30 现状）

A 机 `/opt/yushou/.env` 第 39/40 行 `API_IMAGE` / `WEB_IMAGE`（不含 tag，`deploy.sh` 运行时拼 `:<完整 SHA>`）：

| 镜像源 | 写法（api / web） | 适用场景 | 实测 |
|---|---|---|---|
| `ghcr.nju.edu.cn`（**现网主源**） | `ghcr.nju.edu.cn/ashley-0717/yushou-api` / `...-web` | 默认发布路径；第三方加速站，匿名可拉 | 干净首次拉取 api 18s / web 12s（digest 与 ghcr.io 一致） |
| 阿里云 ACR（**兜底**） | `crpi-<实例ID>-vpc.cn-hangzhou.personal.cr.aliyuncs.com/<命名空间>/yushou-api` / `...-web` | nju 不可达/挂掉；需已 `docker login` 该 VPC 域名 | 同地域秒级；但 `acr-images` 偶发卡死，最近一次成功 tag 可能落后 |
| `ghcr.io`（应急） | `ghcr.io/ashley-0717/yushou-api` / `...-web` | 仅应急，**不建议** | A 机直连仅 0.07 MB/s，615MB 镜像拉不完（2026-12-30 实测） |

切换与回滚步骤（不重启现网、下次部署才生效；`deploy.sh` 失败会自动回滚旧 tag 不动现网）：

```bash
ssh root@114.55.73.253
cp -a /opt/yushou/.env /root/yushou-bak/env-$(date +%Y%m%d-%H%M%S).bak
# 只改 API_IMAGE / WEB_IMAGE 两行（勿整文件覆盖），然后：
cd /opt/yushou && docker compose config -q && grep -n -E '^(API_IMAGE|WEB_IMAGE)=' .env
```

**已知风险**：
- nju 是第三方镜像站，可用性/同步延迟不受控；挂了就按上表把两行改回 ACR（备份文件 `/root/yushou-bak/env-before-nju-20261230-020058.bak` 即切换前 ACR 配置）。
- 当前 ghcr 包为 **public（匿名可拉）**，nju 镜像站也依赖公开可读；**若把包转私有**，需在 A 机配 `read:packages` 的 PAT 并 `docker login ghcr.io`（nju 代理将失效，建议改回 ACR 或直连+token）；此时 `deploy` 的拉取失败会干净报错且自动回滚，不会污染现网。

## 3. A 机一次性迁移（从 jar/静态目录模式切到镜像模式）

> 现网（2026-12-26 09:50 前）为：api 镜像 `eclipse-temurin:21-jre` + 挂载 `app.jar`；web 镜像 `nginx:1.27-alpine` + 挂载 `web/`。迁移前先备份，出问题可按第 5 节回退。

前置：A 机可访问镜像仓库（ghcr.io 或 ACR）；准备只读凭据（ghcr：只读 PAT 勾 `read:packages`；ACR：固定密码）。

```bash
# 0) 在 A 机登录镜像仓库（凭据不要写进脚本/仓库）
docker login ghcr.io -u <github-username>                          # 用 ghcr 时
# docker login crpi-<实例ID>-vpc.cn-hangzhou.personal.cr.aliyuncs.com -u <登录名>   # 用 ACR 时

# 1) 备份现网（compose / nginx / web / app.jar 保留原位也可作回退）
cd /opt/yushou
TS=$(date +%Y%m%d-%H%M%S)
mkdir -p backup-ci-$TS && cp -a docker-compose.yml .env nginx.conf backup-ci-$TS/

# 2) 替换为镜像模式 compose（来源：仓库 deploy/server/docker-compose.yml，与现网环境变量一致，仅改为镜像 + 去掉 jar/web 挂载；
#    2026-12-26 起 compose 也不再挂载 nginx.conf，配置随镜像内置，见 4.2）
# 3) 安装发布脚本 deploy.sh（chmod 700；APP_DIR 默认 /opt/yushou）
# 4) .env 增加 IMAGE_TAG（deploy.sh 首次发布会自动写入，也可手动填当前 master sha）；
#    走 ACR 时同时写 API_IMAGE / WEB_IMAGE（见 2.3）
# 5) 首次发布到当前 master 对应的镜像 tag
bash /opt/yushou/deploy.sh <master-git-sha>
bash /opt/yushou/deploy.sh status
```

迁移注意：
- 镜像模式 compose 不再需要 `/opt/yushou/app.jar` 与 `/opt/yushou/web/`（保留原位可用于回退，不影响运行）。
- `IMAGE_TAG` 是**完整 40 位 git SHA**；`latest` 仅作人工兜底，生产固定用 SHA。
- 首次切换会重建 `yushou-api` 与 `yushou-web` 两个容器（约 1 分钟中断窗口），建议避开使用高峰；因 api 容器重建后容器 IP 会变，`deploy.sh` 每次都会按 **api → web** 顺序重建（nginx 的 `proxy_pass http://api:8080` 在启动时解析 IP）。

## 4. 日常发布与回滚

> 正常发版：**合并/推送 master 后无需手工操作**，流水线 `deploy` job 会自动在 A 机部署本次 `github.sha`（见 4.1）。
> 下面的手动命令用于：自动部署被停用、需要部署历史版本、或需要回滚/查看状态。

```bash
# 手动发布（管理员 SSH 到 A 机；<sha> 为 master 最新提交完整 SHA，Actions 已推送镜像）
bash /opt/yushou/deploy.sh <sha>

# 状态
bash /opt/yushou/deploy.sh status

# 回滚到上一次成功发布的版本（可再次 rollback 反向切回）
bash /opt/yushou/deploy.sh rollback
```

`deploy.sh` 行为：
1. 备份 `.env` 为 `.env.bak.deploy-<时间>`，写入 `IMAGE_TAG=<sha>`；
2. `docker compose pull api web`（拉取失败直接退出，不动现网，并提示应 `docker login` 的仓库域名）；
3. 重建 api → 用容器 IP 轮询 `http://<api-ip>:8080/api/health`（默认最多 180s，出现 `"status":"UP"` 视为通过）；
4. 重建 web → 轮询 `http://127.0.0.1/api/health`；
5. 任一步失败自动切回旧 tag 并重建（同样先 api 后 web），脚本返回非 0；成功则记录 `.deployed_tag` 与 `.deployed_prev_tag`；
6. 日志输出到 `/opt/yushou/deploy.log`（不含任何密钥）；
7. 发布/回滚全程持有 `flock` 发布锁（`/opt/yushou/.deploy.lock`，`DEPLOY_LOCK_TIMEOUT` 默认 600s），自动与手动部署不会交叉。

### 4.1 自动部署（master 合并后自动执行）

```
push master → backend-test / frontend-build → images（ghcr）→ deploy（needs: [images]）
                 └─ acr-images（可选备份，并行；timeout 10min + continue-on-error，不阻塞 deploy）
  deploy：用 Secrets 中的专用密钥 SSH 到 A 机，执行 `ssh root@<A机> <完整 40 位 SHA>`
  A 机 authorized_keys：command="/opt/yushou/deploy_hook.sh",restrict
  hook：校验 SHA → 已是线上版本且健康则跳过 → 否则 exec bash /opt/yushou/deploy.sh <SHA>
  deploy.sh：从 .env 的 API_IMAGE/WEB_IMAGE（现为 ghcr.nju.edu.cn）拉镜像 → 重建 api/web → 健康检查 → 失败回滚旧 tag
```

所需 GitHub Secrets（仓库 Settings → Secrets and variables → Actions）：

| Secret | 值 | 说明 |
|---|---|---|
| `A_DEPLOY_SSH_KEY` | 专用 ed25519 私钥（本机 `~/.ssh/yushou_gh_deploy`） | 与管理员部署密钥分开；在 A 机被 `command=...,restrict` 限制 |
| `A_DEPLOY_HOST` | `114.55.73.253` | A 机公网 IP |
| `A_DEPLOY_USER` | `root` | 可省略，缺省 root |
| `A_DEPLOY_KNOWN_HOSTS` | `ssh-keyscan 114.55.73.253` 的非注释输出 | 固定主机指纹，启用 StrictHostKeyChecking |

仓库 Variable：`A_DEPLOY_ENABLED`（当前 `true`）；设为 `false` 即一键停用自动部署（job 直接跳过，仍可手动 `deploy.sh`）。四个 A_DEPLOY_* Secrets 任一（SSH_KEY/HOST）缺失时 `deploy` job 也会自动跳过并在日志中提示。

A 机一次性配置（已完成；hook 脚本见 `deploy/server/deploy_hook.sh`）：

```bash
install -m 700 deploy/server/deploy_hook.sh /opt/yushou/deploy_hook.sh
# /root/.ssh/authorized_keys 追加（内容为 ~/.ssh/yushou_gh_deploy.pub）：
# command="/opt/yushou/deploy_hook.sh",restrict ssh-ed25519 AAAA... github-actions-a-deploy
```

安全与行为边界：
- **只能部署**：hook 只接受 40 位小写十六进制 SHA，其它任何命令（shell、读文件、`rollback`、`status`）一律拒绝并 `exit 64`；`restrict` 同时禁用 pty / 端口转发 / agent 转发。
- **幂等**：`.deployed_tag` 等于目标 SHA 且 `http://127.0.0.1/api/health` 为 UP 时直接跳过。
- **并发**：deploy job 设 `concurrency: a-machine-deploy`（不取消进行中的部署）；A 机侧 `deploy.sh` 的 `flock` 再兜一层，与手动发布互斥。
- **失败可见**：`deploy.sh` 自动回滚旧 tag 并返回非 0 → Actions 该 job 标红；完整日志在 Actions 页面与 `/opt/yushou/deploy.log`。
- **手动兜底不变**：管理员密钥不受 hook 限制，可正常 `deploy.sh <sha>` / `rollback` / `status`。
- **只更新 A 机，公网自动生效**：自动部署更新 A 机 api + web 容器；2026-12-26 13:58 起 HK 静态已收口（HK nginx `/` 与 `/api/` 均反代 A 机 `114.55.73.253`），**前端/后端发版都不再需要 HK 操作**，HK 本地 `/opt/yushou/web` 与 `web.bak.*` 仅作回滚材料保留（见 `交付物/20_HK静态收口反代A机_发给小鱼.md`）。

### 4.2 前端静态缓存与 nginx 配置来源

- **nginx 配置单一来源**：`deploy/server/nginx.conf` 由 `web/Dockerfile` 打进镜像；A 机 compose **不挂载**宿主机 `nginx.conf`（2026-12-26 起移除，宿主机旧 `/opt/yushou/nginx.conf` 仅留作备份）。改 nginx 配置 = 改仓库文件 → 合并 master → 镜像重建 → 自动部署生效，不再需要在 A 机手工改配置（此前宿主机挂载会静默覆盖镜像内配置）。
- **缓存策略**（`deploy/server/nginx.conf`）：

| 路径 | 响应头 | 原因 |
|---|---|---|
| `/index.html`、SPA 深链回落 | `Cache-Control: no-cache, no-store, must-revalidate` | 入口不缓存，发版后首次访问即拿到新入口（引用新 hash 资源） |
| `/assets/*`（Vite 带内容哈希） | `Cache-Control: public, max-age=31536000, immutable` | 内容变则 URL 变，可一年强缓存 |
| `/favicon.svg`、`/icons.svg`、图片/字体 | `Cache-Control: public, max-age=86400` | 无 hash 的小文件缓存 1 天 |
| 文本资源 | `gzip on`（html/css/js/json/svg） | 入口 JS 约 1MB，压缩后约 1/3 |

- 公网入口（HK nginx）直接透传 A 机返回的缓存头；HK `/` 反代后，公网与 A 机返回字节级一致。

## 5. 回退到旧 jar 模式（应急）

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

## 6. 权限与安全

- A 机部署有两把独立密钥：管理员本机 `~/.ssh/yushou_deploy`（完整登录权限）与 GitHub Actions 专用 `~/.ssh/yushou_gh_deploy`（私钥存仓库 Secret `A_DEPLOY_SSH_KEY`，A 机 `authorized_keys` 用 `command="/opt/yushou/deploy_hook.sh",restrict` 强制限制为「只能部署 40 位 SHA」）。泄露自动部署密钥最多只能触发部署一个已推送的镜像，不能登录 shell、不能回滚、不能改配置；如需彻底吊销：从 `authorized_keys` 删除该行并删除对应 Secrets。
- ghcr.io 登录凭据保存在 A 机 `/root/.docker/config.json`，建议使用**只读** PAT（`read:packages`），不要用带 repo 写权限的 token。当前 A 机主源是 `ghcr.nju.edu.cn` 匿名拉取、不依赖 ghcr.io 登录；仅当 ghcr 包转私有或应急直连 ghcr.io 时才需要该 PAT。
- ACR 固定密码同时保存在 GitHub Secrets（CI 推送）与 A 机 `/root/.docker/config.json`（拉取兜底），仅此两处；个人版固定密码为账号级仓库访问密码，如后续有更细粒度需求再升级企业版 + RAM 子账号。
- ACR 仓库类型选**私有**；镜像内不含 `.env`/密钥（`.dockerignore` 已排除 `.env`；密钥全部运行期由 A 机 `.env` 注入）。
- ghcr 包当前为 **public**（匿名可拉，nju 镜像站亦依赖此前提）；若转私有，A 机需配 `read:packages` token（且 nju 代理失效，见 2.4）。
- Actions 免费额度：私有仓库每月 2000 分钟；本流水线关键路径约 3~5 分钟（2026-12-30 实测：前端 13s / 后端测试 56s / ghcr 镜像 34s / deploy 98s）；`acr-images` 为并行备份 job，另计 40s~10 分钟，不影响 `deploy`。
- `.env` 仍只在 A 机（600），不进仓库、不进镜像（`.dockerignore` 已排除 `.env`、`target`、`node_modules`）。

## 7. 后续可选项

- ~~A 机自动部署~~：已由 4.1 的 `deploy` job（受限 SSH + hook）实现；systemd timer 方案不再需要。
- ~~HK 静态前端收敛~~：✅ 已完成（2026-12-26 13:58）：HK nginx `location /` 反代 A 机，公网与 A 机直连 sha256 字节级一致（`b42e8d21…`），HK 不再保存前端文件；回滚：恢复 HK `nginx.conf.bak.20261226-135810` 并 reload。
- **B 机镜像/数据库变更**：Flyway 迁移仍按数据库约定走 `V*` 脚本 + 提交仓库，不随镜像自动执行。

## 8. 故障排查

| 现象 | 排查 |
|---|---|
| 发布时 A 机 `docker pull ghcr.nju.edu.cn/...` 失败/超时 | 第三方镜像站波动：先重试一次；连续失败则按 2.4 把 `.env` 两行改回 ACR 地址（或应急 `ghcr.io` 但极慢），再 `deploy.sh <tag>`；失败不动现网 |
| 发布后 `docker images` 看不到新 tag / deploy 日志里拉取耗时很长 | 确认 `.env` 的 `API_IMAGE/WEB_IMAGE` 是否为 `ghcr.nju.edu.cn`（误改回 `ghcr.io` 会 0.07 MB/s 拉不动）；`grep -E '^(API_IMAGE|WEB_IMAGE)=' /opt/yushou/.env` |
| `acr-images` job 超时/失败但 `deploy` 正常 | 预期行为（ACR 是可选备份，`continue-on-error` 不影响 run 结论）；如需补推，重跑该 job 或手动推送 |
| nju 不可用且 ACR 无新 tag | 只能走 `ghcr.io` 应急（慢），或等 ACR 推送补上；ghcr 包转私有后需 A 机 `docker login ghcr.io` + `read:packages` |
| `docker compose pull` 报 `unauthorized` / `denied` | 对应仓库域名未登录或凭据失效：ghcr 检查 `docker login ghcr.io` 与 PAT 的 `read:packages`；ACR 检查 `docker login` 域名是否与 `API_IMAGE` 前缀一致、固定密码是否已重置 |
| ACR 拉取超时 / connection refused | VPC 域名仅与 ACR 同地域的阿里云 ECS 内网可达；确认 ACR 实例在华东1（杭州），或改用公网域名 `crpi-<实例ID>.cn-hangzhou.personal.cr.aliyuncs.com` 并 `docker login` 同域名 |
| ACR 推送 403 / denied（Actions 日志） | 检查四个 Secrets 是否齐全且值正确（`ACR_REGISTRY` 不带命名空间、不带协议）；核对 ACR 登录名与固定密码；确认仓库 `yushou-api`/`yushou-web` 已建在对应命名空间下 |
| Actions `images` job 推送 ghcr 403 | 仓库 Settings → Actions 是否允许 `GITHUB_TOKEN` 写 packages；workflow 已有 `packages: write` |
| 发布时 api 健康检查超时 | `docker logs yushou-api --since 5m`；常见为 `.env` 配置缺失或启动报错；脚本已自动回滚旧 tag |
| web 返回 502 但 api 正常 | nginx 解析的 api IP 过期，确认 deploy.sh 已重建 web；或手工 `docker compose up -d --force-recreate web` |
| 想确认线上版本 | `deploy.sh status`（`docker ps` 的 image tag 即 git sha，同时可见镜像来自 ghcr 还是 ACR）；公网前端指纹看首页引用的 `index-*.js` |
| Actions `deploy` job 失败：`Permission denied (publickey)` | 核对 `A_DEPLOY_SSH_KEY` 是否为 `~/.ssh/yushou_gh_deploy` 私钥、A 机 `/root/.ssh/authorized_keys` 是否含对应 `github-actions-a-deploy` 行；`A_DEPLOY_USER` 应为 `root` |
| Actions `deploy` job 失败：`Host key verification failed` | `A_DEPLOY_KNOWN_HOSTS` 与 A 机当前 host key 不一致（重装系统/IP 复用）；重新 `ssh-keyscan 114.55.73.253` 更新该 Secret |
| Actions `deploy` job 失败：`仅接受 40 位 git commit SHA`（exit 64） | 调用方传参被改动；GitHub Actions 正常只传 `GITHUB_SHA`，检查是否有外部脚本复用该密钥 |
| Actions `deploy` job 未执行 | 看是否 `vars.A_DEPLOY_ENABLED=false`、是否配置了 `A_DEPLOY_SSH_KEY`/`A_DEPLOY_HOST`、是否 push master（PR/dev 不部署）；再看 `images` job 是否成功 |
| 自动部署卡住或超时 | `ssh` 执行 `deploy.sh` 最长约 `HEALTH_TIMEOUT`×2；查看 `/opt/yushou/deploy.log` 末尾与 `docker ps`；Job 超时 15 分钟 |
