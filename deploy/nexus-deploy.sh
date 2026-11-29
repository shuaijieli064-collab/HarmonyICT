#!/usr/bin/env bash
# ============================================================
# NEXUS 华为云 ECS 部署脚本（成员 A）
# 用法：
#   ./nexus-deploy.sh install       首次安装 systemd unit（需 sudo）
#   ./nexus-deploy.sh upload        上传构建产物：后端 jar + 前端目录到 /opt/nexus
#   ./nexus-deploy.sh start|stop|restart|status   服务生命周期
#   ./nexus-deploy.sh health        快速健康检查：systemd / 端口 / 后端 /actuator/health / 前端（免 root）
#   ./nexus-deploy.sh pre-demo [EIP] 演示前一键自检：health + 云连通性日志 + 凭据齐备性 + 资源 + 公网探活（需 sudo）
#   ./nexus-deploy.sh enable-nginx  可选：域名备案后启用 nginx 80 同源反代（需 sudo）
# 约定：
#   - 演示口径为 EIP:3000/8080 直连，install 不启用 nginx 80；
#     nginx 仅备案后走同源时由 enable-nginx 显式启用。
#   - 凭据文件 /etc/nexus/nexus.env（权限 600）由运维在 ECS 上手填，脚本只引用不读取内容
#     模板见 deploy/nexus.env.template（只含占位符，禁止填真实值入仓）
#   - 端口口径（develop 收口）：EIP:8080 直连后端、EIP:3000 直连前端，后端默认监听 8080（NEXUS_BACKEND_PORT）
#   - pre-demo 的凭据检查只统计"变量名是否存在且非空"，绝不读取、不回显任何值（红线 3）
#   - 本脚本不含任何密钥，执行时不回显环境变量值
#   - 自检清单与排障见 deploy/HEALTH-CHECK.md；对应方案：docs/cloud-deployment-plan.md 第 6 节（端口口径见 3.4）
# ============================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP_DIR=/opt/nexus
FRONT_DIR="$APP_DIR/nexus-frontend"
JAR_NAME=nexus-backend.jar
# 与 application-prod.yml 默认端口一致；ECS 上改了 NEXUS_BACKEND_PORT 时以同名变量覆盖健康检查
BACKEND_URL="http://127.0.0.1:${NEXUS_BACKEND_PORT:-8080}"
FRONTEND_URL=http://127.0.0.1:3000
HEALTH_URL=$BACKEND_URL/actuator/health
ENV_FILE=/etc/nexus/nexus.env
# 生产必填凭据变量（与 application-prod.yml 占位符一一对应；只用于"是否非空"的存在性检查）
REQUIRED_ENV_KEYS=(
  NEXUS_JWT_SECRET
  NEXUS_RDS_HOST NEXUS_RDS_PORT NEXUS_RDS_DB NEXUS_RDS_USER NEXUS_RDS_PASSWORD
  NEXUS_REDIS_HOST NEXUS_REDIS_PORT
  NEXUS_OBS_ENDPOINT NEXUS_OBS_BUCKET NEXUS_OBS_AK NEXUS_OBS_SK
  NEXUS_AI_MAAS_BASE_URL NEXUS_AI_MAAS_API_KEY NEXUS_AI_MAAS_MODEL NEXUS_AI_MAAS_COMPLETION_PATH
  NEXUS_AI_OCR_IAM_ENDPOINT NEXUS_AI_OCR_ENDPOINT NEXUS_AI_OCR_USERNAME NEXUS_AI_OCR_PASSWORD
  NEXUS_AI_OCR_DOMAIN_NAME NEXUS_AI_OCR_PROJECT_ID
  NEXUS_CORS_ORIGINS
)

log() { printf '[nexus] %s\n' "$*"; }
die() { printf '[nexus][错误] %s\n' "$*" >&2; exit 1; }

# ---- 自检计数与输出（health / pre-demo 共用）----
PASS_COUNT=0
WARN_COUNT=0
FAIL_COUNT=0
pass() { PASS_COUNT=$((PASS_COUNT + 1)); log "通过  $*"; }
warn() { WARN_COUNT=$((WARN_COUNT + 1)); printf '[nexus][告警] %s\n' "$*" >&2; }
fail() { FAIL_COUNT=$((FAIL_COUNT + 1)); printf '[nexus][失败] %s\n' "$*" >&2; }

need_root() {
  [[ "$(id -u)" -eq 0 ]] || die "该操作需要 root，请用 sudo 执行"
}

install_unit() {
  need_root
  log "安装 systemd unit（演示口径：EIP:3000/8080 直连，不启用 nginx 80）"
  install -d -m 755 "$APP_DIR"
  install -d -m 700 /etc/nexus
  cp "$SCRIPT_DIR/nexus-backend.service" /etc/systemd/system/nexus-backend.service
  cp "$SCRIPT_DIR/nexus-frontend.service" /etc/systemd/system/nexus-frontend.service
  systemctl daemon-reload
  log "unit 安装完成；请先创建 /etc/nexus/nexus.env（权限 600）再 start"
  log "如需域名备案后走 80/443 同源反代，再显式执行：$0 enable-nginx"
}

enable_nginx() {
  need_root
  log "启用 nginx 80 同源反代（仅域名备案后使用）"
  if [[ ! -d /etc/nginx/sites-available ]]; then
    die "未检测到 /etc/nginx/sites-available，请先安装 nginx 或手动放置 nginx-nexus.conf"
  fi
  cp "$SCRIPT_DIR/nginx-nexus.conf" /etc/nginx/sites-available/nexus
  ln -sfn /etc/nginx/sites-available/nexus /etc/nginx/sites-enabled/nexus
  nginx -t && systemctl reload nginx
  log "nginx 站点已启用；前端 NEXT_PUBLIC_API_BASE_URL 与 NEXUS_CORS_ORIGINS 需同步改为域名口径"
}

upload_artifacts() {
  local jar_src="${1:-}" front_src="${2:-}"
  [[ -f "$jar_src" ]] || die "未找到后端 jar，用法：$0 upload <backend.jar> <frontend目录>"
  [[ -d "$front_src" ]] || die "未找到前端构建目录，用法：$0 upload <backend.jar> <frontend目录>"
  need_root
  install -d -m 755 "$APP_DIR"
  # 备份旧包，保留最近一份，便于回滚
  if [[ -f "$APP_DIR/$JAR_NAME" ]]; then
    cp -f "$APP_DIR/$JAR_NAME" "$APP_DIR/$JAR_NAME.bak"
    log "已备份旧 jar 到 $APP_DIR/$JAR_NAME.bak"
  fi
  cp -f "$jar_src" "$APP_DIR/$JAR_NAME"
  rm -rf "$FRONT_DIR"
  mkdir -p "$FRONT_DIR"
  cp -a "$front_src/." "$FRONT_DIR/"
  # Next 16 的持久化路由缓存（.next/server/route-cache）会保留上次构建的首页 HTML；
  # 不清会导致新路由/导航已入构建产物却仍返回旧页面（2026-11-29 Ask NEXUS 导航踩坑）。
  rm -rf "$FRONT_DIR/.next/server/route-cache"
  chown -R nexus:nexus "$APP_DIR"
  log "产物上传完成：jar=$APP_DIR/$JAR_NAME front=$FRONT_DIR（已清 route-cache）"
}

# ---- 快速健康检查（免 root）：systemd → 端口 → HTTP ----
check_systemd() {
  local unit
  for unit in nexus-backend nexus-frontend; do
    case "$(systemctl is-active "$unit" 2>/dev/null || true)" in
      active) pass "$unit 服务 active" ;;
      activating) warn "$unit 服务正在启动，稍后重试" ;;
      *) fail "$unit 服务未运行，查看：journalctl -u $unit -n 100" ;;
    esac
  done
}

check_ports() {
  local port label
  for entry in "8080:后端" "3000:前端"; do
    port="${entry%%:*}"; label="${entry#*:}"
    if ss -ltn 2>/dev/null | awk '{print $4}' | grep -qE "[:.]$port\$"; then
      pass "$label 端口 :$port 监听中"
    else
      fail "$label 端口 :$port 未监听"
    fi
  done
}

check_http() {
  if command -v curl >/dev/null 2>&1; then
    if [[ "$(curl -fsS -m 5 "$HEALTH_URL" 2>/dev/null)" == *'"status":"UP"'* ]]; then
      pass "后端 /actuator/health = UP"
    else
      fail "后端未就绪（$HEALTH_URL），查看：journalctl -u nexus-backend -n 100"
    fi
    if curl -fsS -m 5 -o /dev/null "$BACKEND_URL/api/v1/health" 2>/dev/null; then
      pass "后端业务探活 /api/v1/health 可达"
    else
      fail "后端业务探活 /api/v1/health 不可达"
    fi
    if curl -fsS -m 5 -o /dev/null "$FRONTEND_URL" 2>/dev/null; then
      pass "前端 :3000 可访问"
    else
      fail "前端未就绪，查看：journalctl -u nexus-frontend -n 100"
    fi
  else
    warn "未安装 curl，跳过 HTTP 探活"
  fi
}

health_check() {
  log "===== 快速健康检查 ====="
  check_systemd
  check_ports
  check_http
  print_summary
}

# ---- 演示前自检（需 root）：在 health 之上叠加云连通性 / 凭据齐备性 / 资源 / 公网 ----
check_cloud_connectivity() {
  local key latest status
  for key in rds redis obs; do
    # 只取本次启动（-b）最后一次该组件的连通性日志；日志行本身只含状态与桶名，不含凭据
    latest=$(journalctl -u nexus-backend -b --no-pager 2>/dev/null \
      | grep -a "云资源连通性 \[$key\]" | tail -n 1 || true)
    if [[ -z "$latest" ]]; then
      warn "[$key] 本次启动未找到连通性日志（服务可能仍在启动或启动失败）"
      continue
    fi
    # 剥掉"…云资源连通性 [key]: "前缀：取最后一个 "]: " 之后的内容（无 "[" 时 "]" 是字面量，不会当成字符类）
    status="${latest##*]: }"
    case "$key:$status" in
      rds:OK*|obs:OK*) pass "云连通性 [$key]: $status" ;;
      redis:OK*) pass "云连通性 [redis]: OK" ;;
      redis:DEGRADED*) warn "云连通性 [redis]: $status（Redis 为弱依赖，可演示但简报缓存会失效）" ;;
      obs:SKIPPED*) fail "云连通性 [obs]: SKIPPED —— 生产缺 OBS 凭据，上传与原文下载会失败" ;;
      *) fail "云连通性 [$key]: $status" ;;
    esac
  done
}

check_env_file() {
  local key missing=()
  if [[ ! -f "$ENV_FILE" ]]; then
    fail "凭据文件 $ENV_FILE 不存在"
    return
  fi
  local mode
  mode=$(stat -c '%a %U' "$ENV_FILE" 2>/dev/null || echo "未知")
  if [[ "$mode" == "600 root" ]]; then
    pass "凭据文件权限属主 = 600 root"
  else
    warn "凭据文件权限属主 = $mode（建议 chmod 600 && chown root，防其他用户读取）"
  fi
  for key in "${REQUIRED_ENV_KEYS[@]}"; do
    # 仅判断"KEY=非空"是否存在；值不进入任何变量、不回显
    grep -qE "^${key}=.+" "$ENV_FILE" || missing+=("$key")
  done
  if (( ${#missing[@]} == 0 )); then
    pass "凭据齐备：${#REQUIRED_ENV_KEYS[@]} 个必填变量均已填值"
  else
    fail "凭据缺失（仅列变量名）: ${missing[*]}"
  fi
}

check_resources() {
  local free_mb avail_mb
  free_mb=$(df -Pm "$APP_DIR" 2>/dev/null | awk 'NR==2 {print $4}' || true)
  free_mb=${free_mb:-0}
  if (( free_mb >= 1024 )); then
    pass "磁盘剩余 ${free_mb}MB（$APP_DIR）"
  else
    warn "磁盘剩余 ${free_mb}MB，不足 1GB，建议清理：journalctl --vacuum-size=200M"
  fi
  avail_mb=$(awk '/MemAvailable/ {print int($2/1024)}' /proc/meminfo 2>/dev/null || true)
  avail_mb=${avail_mb:-0}
  if (( avail_mb >= 300 )); then
    pass "内存可用 ${avail_mb}MB"
  else
    warn "内存可用仅 ${avail_mb}MB，2vCPU/4GiB 机型偏紧，演示前建议 restart 后端"
  fi
}

check_public() {
  local eip="${1:-}"
  if [[ -z "$eip" ]]; then
    warn "未提供 EIP，跳过公网探活（用法：$0 pre-demo <EIP>）"
    return
  fi
  if curl -fsS -m 5 -o /dev/null "http://$eip:8080/actuator/health" 2>/dev/null; then
    pass "公网 http://$eip:8080/actuator/health 可达（安全组 8080 已放行）"
  else
    fail "公网 http://$eip:8080 不可达，检查安全组入方向 8080 与 EIP 绑定"
  fi
  if curl -fsS -m 5 -o /dev/null "http://$eip:3000" 2>/dev/null; then
    pass "公网 http://$eip:3000 可达（安全组 3000 已放行）"
  else
    fail "公网 http://$eip:3000 不可达，检查安全组入方向 3000 与 EIP 绑定"
  fi
}

print_summary() {
  log "===== 自检结果：通过 $PASS_COUNT 项，告警 $WARN_COUNT 项，失败 $FAIL_COUNT 项 ====="
  if (( FAIL_COUNT > 0 )); then
    return 1
  fi
  return 0
}

pre_demo_check() {
  need_root
  log "===== 演示前自检（pre-demo）====="
  check_systemd
  check_ports
  check_http
  check_cloud_connectivity
  check_env_file
  check_resources
  check_public "${2:-}"
  print_summary
}

case "${1:-}" in
  install)      install_unit ;;
  enable-nginx) enable_nginx ;;
  upload)   upload_artifacts "${2:-}" "${3:-}" ;;
  start)    systemctl start nexus-backend nexus-frontend && log "已启动" ;;
  stop)     systemctl stop nexus-frontend nexus-backend && log "已停止" ;;
  restart)  systemctl restart nexus-backend nexus-frontend && log "已重启" ;;
  status)   systemctl status nexus-backend nexus-frontend --no-pager ;;
  health)   health_check ;;
  pre-demo) pre_demo_check "$@" ;;
  -h|--help|"")
    sed -n '1,20p' "$0"
    ;;
  *) die "未知参数：$1" ;;
esac
