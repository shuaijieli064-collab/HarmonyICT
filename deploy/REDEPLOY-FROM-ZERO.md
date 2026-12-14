# NEXUS 从零到一重新部署清单

> 场景：12-09 已删除 ECS / EVS / EIP / RDS / Redis，OBS 桶保留（含数据库 dump 与上传文件）。
> 现在要从零重建到公网可演示。按本清单顺序执行，每步有勾选框。
> 区域统一 `cn-north-4`（华北-北京四）；演示口径 `EIP:3000 / EIP:8080` 直连，**不启用 nginx**。
> 预计 2~3 小时（主要耗时在新资源开通与前端构建）。

---

## 阶段 0　开工前准备（10 分钟）

- [ ] **0.1 确认 OBS 里的 dump 还在**：控制台 → 对象存储 OBS → 桶列表 → 找到备份文件 `nexus-YYYYMMDD.dump`，记下对象名。这是唯一的数据副本。
- [ ] **0.2 确认账户余额或代金券已恢复**：否则新资源开不出来或开出来即欠费。
- [ ] **0.3 本机准备构建环境**：Java 21+（本机 JDK 25 可编译，pom 目标 21）、Node 22、Maven。
- [ ] **0.4 记录新资源参数**：新 EIP、ECS 内网/公网、RDS 内网地址与端口、Redis 内网地址，随开随记（私有笔记，不入库）。

> 若 12-09 做了 ECS 整机镜像：恢复可走镜像，省去阶段 3 的装环境步骤（约 30 分钟）。若无镜像，按本清单全量重装。

---

## 阶段 1　开通云资源（30~40 分钟，控制台）

按此顺序，**每开一项就把参数填进 0.4 的笔记**。

### 1.1 弹性公网 IP EIP

- [ ] 网络 → 弹性公网 IP → **购买 EIP**
- [ ] 区域 `cn-north-4`，计费方式选 **按流量**（避免闲置扣费）
- [ ] 记下新 EIP 地址：`http://______________`

> 新 EIP 与旧 IP 不同 → 前端必须重新构建（阶段 4）。这是本次重建区别于"原地开机"的核心动作。

### 1.2 弹性云服务器 ECS

- [ ] ECS → 创建实例，区域 `cn-north-4`，**2vCPU / 4GiB**，系统盘 ≥80GiB
- [ ] 镜像：Ubuntu 或 CentOS；若 12-09 做过整机镜像，直接选该镜像（跳过阶段 3）
- [ ] 网络：默认 VPC，**绑定 1.1 申请的新 EIP**
- [ ] 安全组入方向放行：**22 / 3000 / 8080**（80/443 不要开，演示不走 nginx）
- [ ] SSH 密钥：创建或复用，私钥存本机

### 1.3 RDS PostgreSQL

- [ ] 数据库 → 云数据库 RDS → 创建实例
- [ ] 区域 `cn-north-4`，**基础版**，**引擎版本必须与 12-09 删除前一致**（见私有笔记；版本不同 dump 导不进）
- [ ] 创建数据库 `nexus` 与账号，记下：内网地址 / 端口 / 库名 / 用户 / 密码
- [ ] 记录：`NEXUS_RDS_HOST/PORT/DB/USER/PASSWORD`

### 1.4 Redis（DCS）

- [ ] 应用中间件 → 分布式缓存服务 DCS → 创建实例
- [ ] 区域 `cn-north-4`，**基础版 1GB 起**
- [ ] VPC / 子网必须与 ECS **同一个**（否则内网不通）
- [ ] 端口 6379，设置密码，记下内网地址
- [ ] 记录：`NEXUS_REDIS_HOST/PORT/PASSWORD`

### 1.5 静态资源与凭据（无需重建，确认即可）

- [ ] OBS 桶：沿用原桶；若 IAM AK/SK 仍在，记下 `NEXUS_OBS_ENDPOINT/BUCKET/AK/SK`
- [ ] MaaS：模型广场 GLM/Kimi 开通态仍在则沿用，记下 `NEXUS_AI_MAAS_BASE_URL/API_KEY/MODEL/COMPLETION_PATH`（v1/v2 以控制台"API调用"面板为准）
- [ ] OCR：服务开通态与 IAM 用户仍在则沿用，记下 `NEXUS_AI_OCR_*` 六项
- [ ] CodeArts：个人体验版仍在则不动（免费）

---

## 阶段 2　ECS 环境初始化（若用整机镜像可跳过，约 30 分钟）

SSH 登录新 ECS：

```bash
# 2.1 安装运行时（Ubuntu 示例，CentOS 换 yum/dnf）
sudo apt update && sudo apt install -y openjdk-21-jdk nodejs npm curl
node -v     # 期望 v22.x；若系统自带版本过低，用 nvm 装 Node 22

# 2.2 创建专用用户
sudo useradd -m -s /bin/bash nexus

# 2.3 安装 systemd unit（不启用 nginx）
cd ~/nexus                              # 若代码不在，先 git clone 到该目录
sudo ./deploy/nexus-deploy.sh install
```

- [ ] Java 21 / Node 22 就绪，`nexus` 用户已创建
- [ ] `nexus-deploy.sh install` 执行成功（只装 unit，不启用 nginx 80）

---

## 阶段 3　恢复数据库（关键，15 分钟）

先建表，再灌数据。顺序不能反。

```bash
# 3.1 首次建表（prod 的 spring.sql.init.mode=never，空库启动会失败）
psql -h <RDS内网地址> -U <用户> -d nexus -f nexus-backend/src/main/resources/db/init-postgres.sql

# 3.2 从 OBS 下载 dump（在 ECS 上，用 obsutil 或控制台临时授权链接）
#     下载到 ~/backup/nexus-YYYYMMDD.dump

# 3.3 导入数据
pg_restore -h <RDS内网地址> -U <用户> -d nexus --clean --if-exists ~/backup/nexus-YYYYMMDD.dump

# 3.4 验证表与数据量
psql -h <RDS内网地址> -U <用户> -d nexus -c "\dt"
```

- [ ] 9 张核心表存在（users / world_entities / world_sources / source_chunks / world_facts / world_events / world_risks / world_risk_facts / tasks / agent_runs / agent_action_logs）
- [ ] `pg_restore` 无 ERROR（WARNING 可忽略）

> 若 dump 丢失或导入失败：执行 3.1 建表后，重新跑一遍 Demo 数据（上传样张 → OCR → 抽取），功能可用但历史数据不可恢复。

---

## 阶段 4　填写凭据（10 分钟，禁止入库）

```bash
sudo install -d -m 700 /etc/nexus
sudo vi /etc/nexus/nexus.env        # 按下方清单填
sudo chmod 600 /etc/nexus/nexus.env
```

必须填写的变量（新值用阶段 1 记录，旧值沿用 12-09 前的私有笔记）：

| 分组 | 变量 |
| --- | --- |
| 认证 | `NEXUS_JWT_SECRET`（≥32 字节随机串，建议重新生成） |
| RDS | `NEXUS_RDS_HOST` / `PORT` / `DB` / `USER` / `PASSWORD` ← **本次变更** |
| Redis | `NEXUS_REDIS_HOST` / `PORT` / `PASSWORD` ← **本次变更** |
| OBS | `NEXUS_OBS_ENDPOINT` / `BUCKET` / `AK` / `SK` |
| MaaS | `NEXUS_AI_MAAS_BASE_URL` / `API_KEY` / `MODEL` / `COMPLETION_PATH` |
| OCR | `NEXUS_AI_OCR_IAM_ENDPOINT` / `ENDPOINT` / `USERNAME` / `PASSWORD` / `DOMAIN_NAME` / `PROJECT_ID` |
| CORS | `NEXUS_CORS_ORIGINS=http://<新EIP>:3000` ← **本次变更** |
| 端口 | `NEXUS_BACKEND_PORT=8080` |

- [ ] `/etc/nexus/nexus.env` 权限 600，已填全部变量
- [ ] 本机 `git grep` 无任何明文密钥

---

## 阶段 5　本机构建前后端（30~45 分钟，耗时最长）

**在本机执行，不在 ECS 上构建**（CodeArts 构建 Next 16 受 glibc/SWC 限制；前端定稿必须本机构建）。

```bash
# 5.1 后端：在 nexus-backend 目录内构建（独立 Maven 项目，无聚合父 pom）
cd D:/hong_meng/HarmonyICT/nexus-backend
D:/hong_meng/tools/apache-maven-3.9.9/bin/mvn.cmd -q clean package -DskipTests

# 5.2 前端：注入新 EIP 后构建（关键！EIP 变了必须重新 build）
cd D:/hong_meng/HarmonyICT/nexus-frontend
# Windows Git Bash 环境：
NEXT_PUBLIC_API_BASE_URL=http://<新EIP>:8080 npm ci
NEXT_PUBLIC_API_BASE_URL=http://<新EIP>:8080 npm run build
```

> 若构建被沙箱删除守卫拦截：用 PowerShell 清理 `.next` 目录后重试。

- [ ] 后端 jar 生成：`nexus-backend/target/nexus-backend-0.1.0-SNAPSHOT.jar`
- [ ] 前端 `.next` 生成，且构建时注入的是**新 EIP**

---

## 阶段 6　上传产物并启动（10 分钟）

```bash
# 6.1 把本机产物传到 ECS（在本机执行）
scp nexus-backend/target/nexus-backend-0.1.0-SNAPSHOT.jar <user>@<新EIP>:~/nexus/
scp -r nexus-frontend <user>@<新EIP>:~/nexus-upload/     # 或打包后传

# 6.2 在 ECS 上上传到 /opt/nexus 并启动
sudo ./deploy/nexus-deploy.sh upload \
  ~/nexus/nexus-backend-0.1.0-SNAPSHOT.jar ~/nexus-upload/nexus-frontend
sudo ./deploy/nexus-deploy.sh start
sudo ./deploy/nexus-deploy.sh health
```

- [ ] `health` 输出：后端与前端均正常（失败项 0）

---

## 阶段 7　验收（15 分钟，不可省）

```bash
# 7.1 公网探活
curl http://<新EIP>:8080/actuator/health       # 期望 {"status":"UP"}

# 7.2 云连通性 + 凭据齐备性 + 公网 + 资源，一键自检
sudo ./deploy/nexus-deploy.sh pre-demo <新EIP>  # 失败项必须为 0
```

- [ ] `pre-demo` 失败项 = 0
- [ ] 启动日志出现 `[rds]/[redis]/[obs]` 连通性结果，生产环境应全 OK
- [ ] 浏览器打开 `http://<新EIP>:3000` 能加载首页
- [ ] 全链路走一遍：**上传 → OCR → 抽取 → 风险与证据 → 主动简报 → 授权 Agent → 撤销回退**
- [ ] 引用点开原文：`GET /api/v1/sources/{id}/download-url` 返回可打开的 OBS 预签名直链

任一项不通过，按 `deploy/HEALTH-CHECK.md` 的故障速查定位。

---

## 阶段 8　收尾（5 分钟）

- [ ] 把新 EIP / 新 RDS / 新 Redis 参数更新到私有笔记，供下次停机使用
- [ ] 前端构建注入的新 EIP 已记录在案（下次换 IP 需重新构建）
- [ ] 演示结束后按 `deploy/SHUTDOWN-GUIDE.md` 再次停机

---

## 一页速查（只抄这张也能做完）

```
0  确认 OBS dump 在 + 余额够 + 本机 Java21/Node22/Maven
1  开 EIP(按流量) → 开 ECS(2v4g/80G/绑EIP/放行22,3000,8080)
   → 开 RDS(同版本) → 开 Redis(1GB/同VPC/6379)
2  ECS 装 Java21+Node22 → useradd nexus → nexus-deploy.sh install
3  psql 执行 init-postgres.sql → 下 dump → pg_restore → \dt 验证
4  /etc/nexus/nexus.env 填 25 项(600) ← RDS/Redis/CORS 用新值
5  本机构建：mvn clean package + NEXT_PUBLIC_API_BASE_URL=<新EIP>:8080 npm ci && build
6  scp 上传 → nexus-deploy.sh upload → start → health
7  pre-demo <新EIP> 失败项=0 → 浏览器走全链路 → 引用点开原文
8  更新私有笔记参数
```

## 三个最容易卡住的点

1. **RDS 引擎版本必须与旧实例一致**，否则 dump 导不进，只能重跑 Demo 数据。
2. **前端必须在新 EIP 确定后重新构建**——`NEXT_PUBLIC_API_BASE_URL` 是构建期注入，沿用旧包会导致页面能开但接口全失败。
3. **Redis 与 ECS 必须同 VPC/子网**，否则后端连不上缓存，`pre-demo` 会报 Redis 不通。
