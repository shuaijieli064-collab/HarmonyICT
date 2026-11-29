# NEXUS 云上健康检查清单与演示前自检（W-2）

> 用途：云上各服务的健康检查命令 + 演示前自检清单 + 常见故障排障。
> 执行口径：ECS 上以 `sudo` 运行；所有命令**不回显任何凭据值**（红线 3）。
> 配套：`nexus-deploy.sh`（`health` / `pre-demo`）、`docs/cloud-deployment-plan.md` 第 9 节、`deploy/README.md`。

## 1. 一键命令

```bash
# 快速检查（免 root，~5 秒）：systemd 状态 / 端口 / actuator / 业务探活 / 前端
./deploy/nexus-deploy.sh health

# 演示前自检（需 sudo，叠加：云连通性日志 / 凭据齐备性 / 磁盘内存 / 公网探活）
sudo ./deploy/nexus-deploy.sh pre-demo <EIP>
```

`pre-demo` 退出码：0 = 无失败项（告警可接受）；1 = 存在失败项，**演示前必须清零**。
两项检查都只输出「通过 / 告警 / 失败 + 原因」，凭据检查只报**变量名**，不读值。

## 2. 逐服务健康检查命令

| # | 服务 / 组件 | 命令 | 期望结果 | 不通过时看哪里 |
| --- | --- | --- | --- | --- |
| 1 | 后端 systemd | `systemctl is-active nexus-backend` | `active` | `journalctl -u nexus-backend -n 200` |
| 2 | 前端 systemd | `systemctl is-active nexus-frontend` | `active` | `journalctl -u nexus-frontend -n 100` |
| 3 | 端口监听 | `ss -ltn \| grep -E ':(8080\|3000) '` | 两行 LISTEN | 服务未起 / 端口被占 |
| 4 | 后端存活 | `curl -s http://127.0.0.1:8080/actuator/health` | `{"status":"UP"}` | 启动日志异常栈；`DOWN` 多为 RDS 连不上 |
| 5 | 后端业务探活 | `curl -s http://127.0.0.1:8080/api/v1/health` | `code=0, status=UP` | 同上 |
| 6 | 前端页面 | `curl -sI http://127.0.0.1:3000 \| head -1` | `HTTP/1.1 200` | `next start` 日志；`.next` 是否完整上传 |
| 7 | RDS PostgreSQL | `journalctl -u nexus-backend -b \| grep '云资源连通性 \[rds\]' \| tail -1` | `OK: PostgreSQL` | 安全组 5432 内网放行；`NEXUS_RDS_*`；是否执行过 `init-postgres.sql` |
| 8 | Redis | `journalctl -u nexus-backend -b \| grep '云资源连通性 \[redis\]' \| tail -1` | `OK`（`DEGRADED` 可演示但简报缓存失效） | 安全组 6379 内网放行；`NEXUS_REDIS_*` |
| 9 | OBS | `journalctl -u nexus-backend -b \| grep '云资源连通性 \[obs\]' \| tail -1` | `OK: bucket=<桶名>` | 桶是否在同区域；IAM 用户是否有桶权限；`NEXUS_OBS_AK/SK` |
| 10 | MaaS | 上传一份 txt → `status=parsed` 且事实落库（走 `MaasLlmProvider`）；Ask NEXUS 合入后改用 `POST /api/v1/ask` 提问 | 正常结果或**模板降级**（不白屏） | `NEXUS_AI_MAAS_API_KEY/MODEL/COMPLETION_PATH`（v1/v2 与面板一致） |
| 11 | OCR | 上传一张 png/jpg → `status=parsed` | 事实落库 | `NEXUS_AI_OCR_*`；IAM 用户 OCR 权限 |
| 12 | 公网后端 | `curl -s http://<EIP>:8080/actuator/health` | `{"status":"UP"}` | 安全组入方向 8080；EIP 绑定 |
| 13 | 公网前端 | `curl -sI http://<EIP>:3000 \| head -1` | `200` | 安全组入方向 3000；EIP 绑定 |
| 14 | 凭据文件 | `sudo stat -c '%a %U' /etc/nexus/nexus.env` | `600 root` | `chmod 600 / chown root` |
| 15 | 磁盘 / 内存 | `df -h /opt/nexus; free -m` | 磁盘 ≥1GB 可用；可用内存 ≥300MB | `journalctl --vacuum-size=200M`；restart 后端 |
| 16 | 生命周期规则 | 控制台桶 → 生命周期规则（见 `OBS-LIFECYCLE.md`） | `nexus-tier-warm-30d` 等 2 条 Enabled | 按 OBS-LIFECYCLE 第 3 节下发 |

> 第 7–9 项的启动日志由 `CloudConnectChecker` 在每次启动时输出，**取本次启动（`-b`）最后一次**；服务重启多次时旧记录不代表当前状态。

## 3. 演示前自检清单（演示当天 T-30 分钟过一遍）

> 标注「依赖 D3 / D6 / D9」的条目对应 `final-version-sprint.md` 排期中尚未合入 develop 的能力；对应工单合入前这些条目不勾，合入后才纳入自检。

**环境（T-30）**
- [ ] `sudo ./deploy/nexus-deploy.sh pre-demo <EIP>`：失败项 = 0
- [ ] 第 8 项 Redis 为 `OK`（今日简报缓存路径需要，依赖 D6；`DEGRADED` 时简报退化为实时计算）
- [ ] `df -h /opt/nexus` 可用 ≥1GB；`free -m` 可用 ≥300MB
- [ ] 浏览器无痕窗口打开 `http://<EIP>:3000`，首屏 ≤3 秒

**数据（T-20）**
- [ ] 新账号注册 → 登录 → 上传真实资料（pdf/png/txt 各一）→ `status=parsed` → 事实 / 事件 / 风险落库
- [ ] 10 个预设问题全部有回答且**引用可点开原文**（依赖 D3；原文直链由本分支 `GET /api/v1/sources/{id}/download-url` 提供）
- [ ] 驾驶舱"今日简报"卡片可见，每条带 `rule_code`（依赖 D6）
- [ ] 决策推演输出省钱数 / 减少风险数；MaaS 关掉或超时时页面显示模板，不白屏（依赖 D6）
- [ ] Agent 授权操作执行 → 审计轨迹可见；支付类动作被拒绝（审计可视化依赖 D9）

**云资源证据（T-10）**
- [ ] `journalctl -u nexus-backend -b | grep '云资源连通性'` 三行 OK → 截图归档 `docs/evidence/cloud/deploy/`
- [ ] `pre-demo` 输出全文截图归档

**录屏 / 演示（T-0）**
- [ ] 录屏软件就绪，演示账号已登录且数据就位（不用现场注册）
- [ ] 浏览器缩放 100%，关闭通知；准备好 `pre-demo` 终端窗口作为"云上真实运行"佐证
- [ ] 回退预案：若 MaaS 超时 → 展示模板降级；若后端异常 → `sudo ./deploy/nexus-deploy.sh restart && sleep 20 && health`

## 4. 常见故障速查

| 现象 | 最可能原因 | 处置 |
| --- | --- | --- |
| 后端启动即退出，日志 `NEXUS_JWT_SECRET 必须配置` | env 文件缺项或 `EnvironmentFile` 未生效 | `sudo ./deploy/nexus-deploy.sh pre-demo` 看缺失变量名；补值后 `systemctl restart nexus-backend` |
| 日志 `云资源连通性 [rds]: FAIL` | 安全组未放 5432 / 密码错 / 库未建 | 控制台核对 RDS 安全组内网规则；`psql` 手工连一次 |
| 启动报 `relation "xxx" does not exist` | 空库，未执行 `init-postgres.sql` | `psql -h <RDS内网> -U <用户> -d nexus -f nexus-backend/src/main/resources/db/init-postgres.sql` |
| `[obs]: SKIPPED` | `NEXUS_OBS_AK/SK` 为空 | 补值；SKIPPED 在生产是**失败项**，不是可忽略 |
| 上传 413 / 前端 20MB 限制 | 走了 nginx 且 `client_max_body_size` 未调 | 演示口径为 EIP 直连，不经 nginx；若启用 nginx 则核 `nginx-nexus.conf` |
| 公网 8080 超时但本机 curl 正常 | 安全组入方向未放 8080 | 控制台加入方向 TCP 8080 `0.0.0.0/0` |
| 前端 502 / 页面空白 | `NEXT_PUBLIC_API_BASE_URL` 构建期指向错误 | 用 `http://<EIP>:8080` 重新 `npm run build` 后 `upload` |
| 引用点开原文 404 | 对象被生命周期过期或 `obs_key` 与桶不一致 | 查桶对象是否存在；过期策略见 `OBS-LIFECYCLE.md` |
| 浏览器打开原文提示签名不匹配 | 手工改动了直链参数 | 直链只能原样使用；过期后重新调 `download-url` |
| 预签名链接过期 | 默认 10 分钟 | 前端对 403/404 重新请求 `download-url`，不要缓存直链 |

## 5. 红线对照

| 红线 | 本清单的落点 |
| --- | --- |
| 凭据不进日志 / 对话 / 截图 | `pre-demo` 只报变量名；启动日志只打桶名与状态；**不要** `cat /etc/nexus/nexus.env` 或 `env \| grep NEXUS` |
| `user_id` 严格隔离 | `download-url` 跨用户返回 `90002`（`SourceDownloadUrlHttpIntegrationTest`） |
| 演示与代码一致 | 清单中每一项都对应可执行命令或已有自动化测试，不列未实现的检查 |

## 6. 变更记录

| 日期 | 说明 |
| --- | --- |
| 2026-11-29 | 首版（W-2）：`health` 扩展为 systemd/端口/双探活；新增 `pre-demo` 一键自检；16 项逐服务命令；演示前清单；故障速查 |
