#!/usr/bin/env bash
# 御助手 A 机镜像发布脚本（支持手动与 GitHub Actions 自动触发）
#
# 用法：
#   deploy.sh <git-sha>   拉取并切换到指定版本镜像（自动备份 .env、健康检查、失败自动回滚）
#   deploy.sh rollback    回滚到上一次成功发布的版本
#   deploy.sh status      查看当前部署版本、容器状态与健康检查
#
# 环境变量（可选）：
#   APP_DIR=/opt/yushou           应用目录（含 .env、docker-compose.yml）
#   COMPOSE_FILE=docker-compose.yml
#   HEALTH_TIMEOUT=180            api 启动健康检查超时（秒）
#   DEPLOY_LOCK_TIMEOUT=600       等待发布锁超时（秒）：同一时刻只允许一个发布/回滚流程
#
# 说明：
# - 要求 APP_DIR/docker-compose.yml 已是镜像模式（api/web 的 image 引用 IMAGE_TAG）。
# - 镜像来源由 .env 的 API_IMAGE / WEB_IMAGE 决定：缺省为 ghcr.io/ashley-0717/...，
#   切到阿里云 ACR 时在 .env 写入这两项（如 crpi-<实例ID>-vpc.cn-hangzhou.personal.cr.aliyuncs.com/<ns>/yushou-api）。
#   使用私有仓库前需在 A 机执行一次 `docker login <registry>`。
# - 本脚本不输出 .env 内容；日志写入 APP_DIR/deploy.log。
# - nginx 的 `proxy_pass http://api:8080` 在启动时解析一次 api 容器 IP，api 重建后 IP 会变，
#   因此每次发布都按「先 api（经容器 IP 做健康检查）→ 再 web」顺序重建两个容器。
set -Eeuo pipefail

APP_DIR="${APP_DIR:-/opt/yushou}"
COMPOSE_FILE="${COMPOSE_FILE:-docker-compose.yml}"
HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-180}"
DEPLOY_LOCK_TIMEOUT="${DEPLOY_LOCK_TIMEOUT:-600}"
ENV_FILE="${APP_DIR}/.env"
STATE_FILE="${APP_DIR}/.deployed_tag"
PREV_FILE="${APP_DIR}/.deployed_prev_tag"
LOG_FILE="${APP_DIR}/deploy.log"

log() {
  printf '[%s] %s\n' "$(date '+%F %T')" "$*" | tee -a "$LOG_FILE"
}

die() {
  log "ERROR: $*" >&2
  exit 1
}

usage() {
  sed -n '2,/^[^#]/p' "$0" | sed -n '/^#/p' | sed 's/^# \{0,1\}//'
}

compose() {
  (cd "$APP_DIR" && docker compose -f "$COMPOSE_FILE" "$@")
}

acquire_lock() {
  local lock_file="${APP_DIR}/.deploy.lock"
  exec 9>"$lock_file"
  if ! flock -w "$DEPLOY_LOCK_TIMEOUT" 9; then
    die "等待发布锁超时（${DEPLOY_LOCK_TIMEOUT}s，${lock_file} 被其它发布/回滚流程占用）"
  fi
}

env_get() { # key
  local key="$1"
  [ -f "$ENV_FILE" ] || return 1
  sed -n "s/^${key}=//p" "$ENV_FILE" | tail -n 1
}

env_set() { # key value
  local key="$1" val="$2" tmp
  [ -f "$ENV_FILE" ] || die "缺少 ${ENV_FILE}"
  tmp="$(mktemp "${ENV_FILE}.XXXXXX")"
  if grep -qE "^${key}=" "$ENV_FILE"; then
    sed -E "s#^${key}=.*#${key}=${val}#" "$ENV_FILE" > "$tmp"
  else
    cat "$ENV_FILE" > "$tmp"
    printf '\n%s=%s\n' "$key" "$val" >> "$tmp"
  fi
  chmod 600 "$tmp"
  # 覆盖内容而不是 mv，保留 .env 原 inode / 属主
  cat "$tmp" > "$ENV_FILE"
  rm -f "$tmp"
}

api_ip() {
  docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' yushou-api 2>/dev/null | head -n 1
}

image_registry() {
  local img
  img="$(env_get API_IMAGE || true)"
  [ -n "$img" ] || img="ghcr.io/ashley-0717/yushou-api"
  printf '%s' "${img%%/*}"
}

wait_api() {
  local deadline=$(( $(date +%s) + HEALTH_TIMEOUT )) ip
  while [ "$(date +%s)" -lt "$deadline" ]; do
    ip="$(api_ip || true)"
    if [ -n "$ip" ] && curl -fsS -m 3 "http://${ip}:8080/api/health" 2>/dev/null | grep -q '"status":"UP"'; then
      return 0
    fi
    sleep 3
  done
  return 1
}

wait_web() {
  local deadline=$(( $(date +%s) + 60 ))
  while [ "$(date +%s)" -lt "$deadline" ]; do
    if curl -fsS -m 3 http://127.0.0.1/api/health 2>/dev/null | grep -q '"status":"UP"'; then
      return 0
    fi
    sleep 2
  done
  return 1
}

switch_tag() { # tag
  local tag="$1"
  export IMAGE_TAG="$tag"
  log "切换镜像版本 -> ${tag}"

  log "拉取镜像 ${tag}"
  if ! compose pull api web; then
    log "镜像拉取失败：私有仓库需先在 A 机登录：docker login $(image_registry)"
    return 1
  fi

  log "重建 api 容器 (${tag})"
  compose up -d --no-deps --force-recreate api || return 1
  if ! wait_api; then
    log "api 健康检查失败 (${tag}，超时 ${HEALTH_TIMEOUT}s)"
    return 1
  fi

  log "重建 web 容器 (${tag})"
  compose up -d --no-deps --force-recreate web || return 1
  if ! wait_web; then
    log "web 入口健康检查失败 (${tag})"
    return 1
  fi

  log "服务健康检查通过 (${tag})"
}

deploy_tag() { # new_tag
  local new="$1" old
  [ -f "$ENV_FILE" ] || die "缺少 ${ENV_FILE}"
  grep -q 'IMAGE_TAG' "${APP_DIR}/${COMPOSE_FILE}" 2>/dev/null \
    || die "compose 文件不是镜像模式（未引用 IMAGE_TAG），请先按 docs/CI_CD_与镜像部署说明.md 完成迁移"

  old="$(env_get IMAGE_TAG || true)"
  [ -n "$old" ] || old="$(cat "$STATE_FILE" 2>/dev/null || true)"

  log "开始发布 tag=${new}（当前 ${old:-unknown}）"
  export IMAGE_TAG="$new"
  if ! compose pull api web; then
    log "镜像拉取失败，未改动现网（当前仍为 ${old:-unknown}）；私有仓库需先在 A 机登录：docker login $(image_registry)"
    return 1
  fi

  cp -a "$ENV_FILE" "${ENV_FILE}.bak.deploy-$(date +%Y%m%d-%H%M%S)"
  env_set IMAGE_TAG "$new"

  if switch_tag "$new"; then
    if [ -n "$old" ] && [ "$old" != "$new" ]; then
      printf '%s\n' "$old" > "$PREV_FILE"
    fi
    printf '%s\n' "$new" > "$STATE_FILE"
    log "发布成功 tag=${new}"
    return 0
  fi

  log "发布失败，执行自动回滚"
  if [ -n "$old" ] && [ "$old" != "$new" ]; then
    env_set IMAGE_TAG "$old"
    if switch_tag "$old"; then
      log "已回滚到 tag=${old}"
    else
      log "回滚也失败！请人工介入（.env 的 IMAGE_TAG=${old}）"
    fi
  else
    log "无可回滚的旧版本，请人工检查"
  fi
  return 1
}

rollback_tag() {
  local cur prev
  [ -f "$PREV_FILE" ] || die "没有可回滚的上一版本（${PREV_FILE} 不存在）"
  prev="$(cat "$PREV_FILE")"
  [ -n "$prev" ] || die "${PREV_FILE} 为空"
  cur="$(cat "$STATE_FILE" 2>/dev/null || env_get IMAGE_TAG || true)"

  cp -a "$ENV_FILE" "${ENV_FILE}.bak.rollback-$(date +%Y%m%d-%H%M%S)"
  log "回滚：${cur:-current} -> ${prev}"
  env_set IMAGE_TAG "$prev"
  if switch_tag "$prev"; then
    [ -n "$cur" ] && printf '%s\n' "$cur" > "$PREV_FILE"
    printf '%s\n' "$prev" > "$STATE_FILE"
    log "回滚成功 tag=${prev}"
  else
    [ -n "$cur" ] && env_set IMAGE_TAG "$cur"
    die "回滚失败，请人工检查"
  fi
}

status_info() {
  log "state: deployed=$(cat "$STATE_FILE" 2>/dev/null || echo unknown) prev=$(cat "$PREV_FILE" 2>/dev/null || echo -)"
  (cd "$APP_DIR" && docker ps --filter 'name=^/yushou-(api|web)$' --format 'table {{.Names}}\t{{.Image}}\t{{.Status}}')
  printf 'local /api/health: '
  curl -fsS -m 5 http://127.0.0.1/api/health 2>/dev/null || printf 'FAILED'
  echo
}

main() {
  case "${1:-}" in
    status)
      status_info
      ;;
    rollback)
      acquire_lock
      rollback_tag
      ;;
    ""|-h|--help|help)
      usage
      ;;
    *)
      if [[ ! "$1" =~ ^[0-9a-f]{7,40}$ ]]; then
        die "tag 需为 7~40 位 git SHA（如 a321105...）：$1"
      fi
      acquire_lock
      deploy_tag "$1"
      ;;
  esac
}

main "$@"
