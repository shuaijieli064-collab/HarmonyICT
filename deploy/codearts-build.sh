#!/usr/bin/env bash
# NEXUS CodeArts / 本地通用构建入口
# 用法（在仓库根目录执行，脚本自行定位）:
#   bash deploy/codearts-build.sh backend
#   bash deploy/codearts-build.sh frontend
# CodeArts 编译构建任务里只需填上面其中一条命令，避免手工填工作目录/命令出错。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# 前端 API 基址：CodeArts 里配到环境变量，缺省用已开通的演示 EIP。
API_BASE="${NEXT_PUBLIC_API_BASE_URL:-http://1.92.144.164:8080}"

case "${1:-}" in
  backend)
    # nexus-backend 是独立 Maven 项目（无聚合父 pom），必须在其目录内构建。
    cd "$ROOT/nexus-backend"
    mvn -q clean package -DskipTests
    echo "BACKEND_BUILD_OK: $ROOT/nexus-backend/target/nexus-backend-0.1.0-SNAPSHOT.jar"
    ;;
  frontend)
    cd "$ROOT/nexus-frontend"
    NEXT_PUBLIC_API_BASE_URL="$API_BASE" npm ci --no-audit --no-fund
    NEXT_PUBLIC_API_BASE_URL="$API_BASE" npm run build
    echo "FRONTEND_BUILD_OK: $ROOT/nexus-frontend/.next (API_BASE=$API_BASE)"
    ;;
  *)
    echo "Usage: $0 {backend|frontend}" >&2
    exit 1
    ;;
esac
