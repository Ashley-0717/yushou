#!/usr/bin/env bash
# GitHub Actions 自动部署入口（A 机）
#
# 由 /root/.ssh/authorized_keys 里的 command="..." 强制调用，只用于 CI 触发发布：
#   ssh -i <部署专用私钥> root@<A机> <40位 git-sha>
#
# 安全约束：
# - 只接受 40 位小写十六进制 SHA；任何其它命令（shell、查看文件、rollback 等）一律拒绝（exit 64）。
# - 目标版本已是当前线上版本且 /api/health 正常时直接跳过（幂等），避免重复发布。
# - 实际发布委托给 deploy.sh（内部有发布互斥锁、健康检查、失败自动回滚）。
# - 不提供 rollback / status 入口：回滚仍由管理员手动登录 A 机执行。
set -Eeuo pipefail
export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

APP_DIR="${APP_DIR:-/opt/yushou}"
STATE_FILE="${APP_DIR}/.deployed_tag"
LOG_FILE="${APP_DIR}/deploy.log"

log() {
  printf '[%s] [auto] %s\n' "$(date '+%F %T')" "$*" | tee -a "$LOG_FILE"
}

cmd="${SSH_ORIGINAL_COMMAND:-}"
if [[ ! "$cmd" =~ ^[0-9a-f]{40}$ ]]; then
  echo "仅接受 40 位 git commit SHA（由 GitHub Actions 自动部署调用）；其它命令请使用管理员密钥登录。" >&2
  log "拒绝非法自动部署请求: ${cmd:0:80}"
  exit 64
fi

sha="$cmd"
deployed="$(cat "$STATE_FILE" 2>/dev/null || true)"
health="$(curl -fsS -m 5 http://127.0.0.1/api/health 2>/dev/null || true)"
if [ "$deployed" = "$sha" ] && [[ "$health" == *'"status":"UP"'* ]]; then
  log "已在运行 ${sha} 且健康，跳过自动部署"
  exit 0
fi

log "GitHub Actions 触发自动部署 sha=${sha}（当前 ${deployed:-unknown}）"
exec bash "${APP_DIR}/deploy.sh" "$sha"
