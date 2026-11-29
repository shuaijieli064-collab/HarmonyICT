# NEXUS · CodeArts 流水线控制台操作手册

> 用途：补齐云资源第 9 项 CodeArts（赛题必选，验收口径见 `docs/NEXUS-立项与三人推进计划.md` 第 14/121 行：操作录屏 + 仓库提交记录）。
> 分工：**控制台开通/授权/GitHub 绑定只能账号持有人本人操作**（Agent 无控制台登录态）；本手册把每一步的填值和命令固化，照抄即可，不用自己判断。
> 代码源口径：GitHub 仓库 `shuaijieli064-collab/HarmonyICT`，分支 `develop`（方案 3.3：不迁移仓库，GitHub 直连）。
> 区域：`cn-north-4`；演示 EIP：`1.92.144.164`（如已更换，全局替换本文件该地址）。
> 留证目录：`docs/evidence/cloud/codearts/`，命名遵循 `docs/evidence/README.md`，截图**不得包含** AK/SK、密码、API Key 的值。
> 界面用词：新版「华为云码道 CodeArts」把旧版的「项目」改叫 **工作台**，本手册以实际界面为准。

---

## 0. 前置确认（2 分钟）

- [x] 当前 `develop` HEAD `965eaa6`（PR #38 后），GitHub Actions CI 双 job 全绿（后端 158 测试 / 前端 build+lint）。
- [x] 仓库内 `deploy/codearts-build.sh` 已存在，已本地实跑 `backend` 分支产出 jar。
- [x] CodeArts 体验版额度可用（1 并发构建 / 1800 分钟每月，跑一次构建足够）。

## 1. 开通与建工作台（控制台，用户本人）

1. 打开 `console.huaweicloud.com` → 搜索 **码道**（旧名"CodeArts"可能搜不到）→ 开通**体验版**（免费），区域 `华北-北京四 / cn-north-4`，取消自动续费。
2. 进入 CodeArts 控制台 → **工作台** → **新建工作台** → 选 **Scrum** 模板 → 名称 `NEXUS` → 区域 `cn-north-4`。
3. 留证：
   - 开通成功页 → `docs/evidence/cloud/codearts/20261129-v3-codearts-开通.png`
   - 工作台首页 → `docs/evidence/cloud/codearts/20261129-v4-codearts-NEXUS项目创建.png`

## 2. 绑定 GitHub 代码源（控制台，用户本人）

> 关键：不要迁仓库到 CodeArts Repo（会破坏现有 PR 协作与提交记录）。

1. 工作台内 → **持续交付** → **编译构建** → **新建构建任务**（任务名 `nexus-backend-build`）。
2. 代码源选 **GitHub**（仅点图标不会触发授权）。
3. **服务扩展点**（新版界面必有，红 `*`，默认"暂无扩展点"）→ 点 **新建** → 类型 GitHub → 名称 `nexus-github` → 按提示完成 GitHub 授权（用仓库所属账号，只给读权限；若要求 Token，只含 repo 读权限，且禁止截图/入库/贴对话）。
4. 回到任务页：服务扩展点选 `nexus-github` → 代码仓选 `HarmonyICT` → 默认分支选 `develop`。
5. 委托URN 留空、超时 30 分钟保持默认。
6. 留证：代码源绑定成功页截图 → `docs/evidence/cloud/codearts/20261129-v5-github-绑定.png`（截图含仓库名和分支即可，不含 token）。

## 3. 后端构建任务（控制台，用户本人）

1. 模板选 **Maven**，工具版本 `maven3.9.5-jdk21` 保持默认。
2. **代码下载配置**保持默认（**分支** / 克隆深度 1 / 三个开关全关）。CodeArts 把仓库根目录 checkout 到工作区。
3. **关键**：Maven 模板自带的"Maven构建"步骤默认从仓库根找 `pom.xml`，会失败（后端是独立 Maven 项目，`pom.xml` 在 `nexus-backend/`）。点开该步骤，在 **命令** 框把默认整段**全选删掉**，只填一条：

   ```
   bash deploy/codearts-build.sh backend
   ```

   - 该步骤没有独立"工作目录"字段；脚本用 `dirname` 自定位到仓库根再 `cd nexus-backend`，无需 `cd $WORKSPACE`。
   - 步骤显示名称建议改为 `NEXUS 后端构建（脚本）`；"失败后是否继续运行"保持 **否**；折叠项（setting / 发布依赖 / 单元测试 / 缓存）全部不动。
4. **上传软件包到软件发布库**步骤保持默认 `**/target/*.jar`——递归通配，能匹配 `nexus-backend/target/nexus-backend-0.1.0-SNAPSHOT.jar`，不用改。
5. 不要在此任务里跑 `mvn test`——后端 158 测试由 GitHub Actions 把关；CodeArts 这里只出包（赛题构建触点）。
6. 点 **保存** → 回任务列表点 **执行**；建议从保存开始录屏，一直录到成功页。
7. 留证：
   - 构建成功页截图 → `docs/evidence/cloud/codearts/20261129-v7-codearts-构建成功.png`（构建 `#20261129.1`，成功，2 分 49 秒）
   - 操作录屏 → `docs/evidence/cloud/codearts/20261129-v6-codearts-构建录屏.mp4`（141 秒，20MB）

## 4. 前端构建任务（可选，控制台，用户本人）

> 系统已手工部署上线；本节属于锦上添花，时间紧可跳过，不影响答辩与赛题证据。

1. 再建一个构建任务，代码源同上（GitHub `develop`）。
2. 模板选 **npm**（或空模板），运行环境 **Node 20**。
3. 在任务的 **环境变量/构建参数** 里加一条（**值不是密钥，可明文**：前端 API 基址）：

   ```
   NEXT_PUBLIC_API_BASE_URL = http://1.92.144.164:8080
   ```

4. 构建命令填：

   ```
   bash deploy/codearts-build.sh frontend
   ```

5. 归档产物填：`nexus-frontend/.next/`（连同 `public/`、`package.json`，或按 CodeArts 归档规则打包 `nexus-frontend/` 排除 `node_modules`）。
6. 留证：构建成功页截图 → `docs/evidence/cloud/codearts/20261129-v8-frontend-构建.png`。

## 5. 部署任务（可选，控制台，用户本人）

> 部署目标就是已上线的 ECS（`1.92.144.164`），CodeArts 负责"构建→上传→重启→健康检查"，与现有 `deploy/nexus-deploy.sh` 不冲突。

1. **基础资源管理** → **主机集群** → 新建集群 → 加入 ECS 主机（用已配好的免密 SSH 私钥，凭据存 CodeArts 凭据管理，**不入库**）。
2. **持续交付** → **部署** → 新建部署应用，来源选第 3、4 步的构建任务。
3. 部署步骤（对应 `nexus-deploy.sh` 语义）：上传包 → 备份旧包 → `systemctl restart nexus-backend nexus-frontend` → 健康检查 `curl http://127.0.0.1:8080/actuator/health`。
4. **凭据注入**：ECS 上 `/etc/nexus/nexus.env`（权限 600）已是现成的，CodeArts 部署任务不要重新写凭据；如需在 CodeArts 侧引用，一律走"凭据管理"，禁止明文写入流水线脚本或仓库。
5. 留证：部署成功页截图 → `docs/evidence/cloud/codearts/20261129-v9-部署.png`。

## 6. 流水线串联（可选，控制台，用户本人）

1. **持续交付** → **流水线** → 新建，阶段为「构建（后端+前端）→ 部署」。
2. 用流水线参数传递版本号（如 `${BUILD_NUMBER}`），保证构建与部署包一致。
3. 触发一次完整流水线，确认端到端绿。
4. 留证：流水线运行成功页截图 → `docs/evidence/cloud/codearts/20261129-v10-pipeline-验收.png`。

## 7. 完成后回填

- [x] 控制台实操证据已归档：开通 `v3`、工作台 `v4`、GitHub 绑定 `v5`、构建录屏 `v6`、构建成功 `v7`（均不含凭据值）。
- [x] `deploy/CLOUD-OPENING-CHECKLIST.md` 第 2 节第 1 项 CodeArts 改为 ☑，第 5 节标记 9 项资源开通完成。
- [x] 仓库提交记录即 CodeArts 辅助开发的佐证（本仓库 PR #35/#36/#37/#38 及本轮 PR 的中文提交信息）。
- [ ] 可选锦上添花（非赛题必需）：第 4 节前端构建任务、第 5 节部署任务、第 6 节流水线串联；系统已手工部署上线，不做不影响答辩。

## 8. 红线（不可破）

- AK/SK、密码、API Key 的**值**不截图、不回显、不入库、不进流水线文本。
- 风险结论只由规则产生（`rule_code` 可追溯），模型只做解释。
- Agent 仅 L0–L2 授权，不碰支付交易。
