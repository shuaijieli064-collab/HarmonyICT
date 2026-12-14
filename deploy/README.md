# NEXUS 华为云 ECS 部署说明

> 配套方案：`docs/cloud-deployment-plan.md`。本目录归云部署线独占，根目录 `README.md` 归前端交付线，勿混写。
> 前置：代金券到账、9 项云资源开通、凭据已填入 ECS `/etc/nexus/nexus.env`（权限 600，不入库）。

## 1. 目录内容

| 文件 | 用途 |
| --- | --- |
| `nexus-backend.service` | systemd unit：以 `prod` profile 启动后端 jar |
| `nexus-frontend.service` | systemd unit：`next start` 启动前端（:3000） |
| `nginx-nexus.conf` | nginx 站点：监听 80，`/api` 反代 :8080，其余走 :3000，上传上限 20M（**仅域名备案后同源部署时启用**；演示口径 EIP:3000/8080 直连无需 nginx） |
| `nexus-deploy.sh` | 安装 / 上传 / 启停 / 状态 / 健康检查脚本；`health` 免 root 快检（systemd / 端口 / 双探活 / 前端），`pre-demo <EIP>` 演示前一键自检（叠加云连通性日志 / 凭据齐备性 / 资源 / 公网）；`install` 不启用 nginx，备案后可用 `enable-nginx` 显式启用 |
| `nexus.env.template` | ECS 凭据模板（只含占位符，复制到 `/etc/nexus/nexus.env` 后填真实值） |
| `HEALTH-CHECK.md` | 16 项逐服务健康检查命令、演示前自检清单（T-30/T-20/T-10/T-0）、常见故障速查（W-2） |
| `OBS-LIFECYCLE.md` + `obs-lifecycle.json` | OBS 桶生命周期策略方案：30 天转低频 + 清理碎片；控制台 / obsutil 两种下发方式；与预签名下载的衔接（W-1） |
| **`SHUTDOWN-GUIDE.md`** | **全服务停止操作指导（照此逐条执行）**：12 阶段，每步写清路径、点什么、期望结果、一页速查。代金券耗尽时从第一页做到最后一页即可 |
| `COST-CONTROL.md` | 云资源启停与成本控制：D0/D1/D2 三档运行模式、逐资源停机口径（哪些关机照收）、五个计费坑；**附录 A 为 D1 逐步停机单**、**附录 B 为 D0 全部停用单**、**附录 C 为全服务关闭核对表** |

## 2. 首次部署步骤（在 ECS 上，Ubuntu/CentOS）

```bash
# 1) 安装运行时：Java 21、Node 22（与本机构建版本一致）、可选 nginx（仅备案后同源用）；创建专用用户
sudo useradd -m -s /bin/bash nexus

# 2) 写入凭据（仅本机，禁止入库/回显）
sudo install -d -m 700 /etc/nexus
sudo vi /etc/nexus/nexus.env      # 见下方变量清单，chmod 600
sudo chmod 600 /etc/nexus/nexus.env

# 3) 构建产物（本机；CodeArts 构建 Next 16 受 glibc/SWC 限制，前端定稿本机构建）
#    后端：nexus-backend 是独立 Maven 项目（无聚合父 pom），须在其目录内构建
#         cd nexus-backend && mvn -q clean package -DskipTests
#    前端：cd nexus-frontend && NEXT_PUBLIC_API_BASE_URL=http://<EIP>:8080 npm ci && npm run build

# 4) 安装 unit（不启用 nginx），上传产物，启动
sudo ./deploy/nexus-deploy.sh install
sudo ./deploy/nexus-deploy.sh upload \
  nexus-backend/target/nexus-backend-0.1.0-SNAPSHOT.jar nexus-frontend
sudo ./deploy/nexus-deploy.sh start
sudo ./deploy/nexus-deploy.sh health
```

**nginx 为可选项**：演示口径为 EIP:3000/8080 直连，`install` 不会启用 nginx 80。仅当域名备案完成、要走 80/443 同源反代时，才显式执行 `sudo ./deploy/nexus-deploy.sh enable-nginx`，并同步把 `NEXT_PUBLIC_API_BASE_URL` 改为域名根路径、`NEXUS_CORS_ORIGINS` 改为域名后重新构建前端、重启服务。

## 3. 凭据变量清单（`/etc/nexus/nexus.env`）

只列变量名，值由云控制台获取后填入本机文件：

- `NEXUS_JWT_SECRET`（≥32 字节随机串）
- `NEXUS_RDS_HOST/PORT/DB/USER/PASSWORD`
- `NEXUS_REDIS_HOST/PORT/PASSWORD`
- `NEXUS_OBS_ENDPOINT/BUCKET/AK/SK`
- `NEXUS_AI_MAAS_BASE_URL/API_KEY/MODEL/COMPLETION_PATH`
- `NEXUS_AI_OCR_IAM_ENDPOINT/ENDPOINT/USERNAME/PASSWORD/DOMAIN_NAME/PROJECT_ID`
- `NEXUS_CORS_ORIGINS`（前端入口地址，演示口径为 `http://<EIP>:3000`；备案后改域名，逗号分隔）

红线：禁止把任一值写入仓库、流水线文本、日志或对话；`git grep` 终检必须无明文密钥。

## 4. 首次建表（关键）

`application-prod.yml` 中 `spring.sql.init.mode=never`，空库启动会因无表失败。首次部署 RDS 后手工执行一次：

```bash
psql -h <RDS内网地址> -U <用户> -d nexus -f nexus-backend/src/main/resources/db/init-postgres.sql
```

## 5. 验收清单

- `curl http://<EIP>:8080/actuator/health` → `{"status":"UP"}`
- 启动日志 `journalctl -u nexus-backend -n 200` 出现 `[rds]/[redis]/[obs]` 连通性结果（OBS 无凭据时为 SKIPPED，生产应 OK）
- 上传 → OCR → MaaS → 落库 → 风险 → Agent 全链路公网可演示
- `sudo ./nexus-deploy.sh health` 后端与前端均正常；演示前 `sudo ./nexus-deploy.sh pre-demo <EIP>` 失败项 = 0（逐项口径见 `HEALTH-CHECK.md`）
- 引用点开原文：`GET /api/v1/sources/{id}/download-url` 返回 OBS 预签名直链，浏览器可直接打开（契约 `api-specification.md` 4.5）

## 6. 回退

`upload` 会保留上一份 jar 为 `nexus-backend.jar.bak`：停服务 → 用备份覆盖当前 jar → 重启 → 健康检查。
