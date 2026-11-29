# NEXUS · CodeArts 流水线控制台操作手册

> 用途：补齐云资源第 9 项 CodeArts（赛题必选，验收口径见 `docs/NEXUS-立项与三人推进计划.md` 第 14/121 行：操作录屏 + 仓库提交记录）。
> 分工：**控制台开通/授权/GitHub 绑定只能账号持有人本人操作**（Agent 无控制台登录态）；本手册把每一步的填值和命令固化，照抄即可，不用自己判断。
> 代码源口径：GitHub 仓库 `shuaijieli064-collab/HarmonyICT`，分支 `develop`（方案 3.3：不迁移仓库，GitHub 直连）。
> 区域：`cn-north-4`；演示 EIP：`1.92.144.164`（如已更换，全局替换本文件该地址）。
> 留证目录：`docs/evidence/cloud/codearts/`，命名遵循 `docs/evidence/README.md`，截图**不得包含** AK/SK、密码、API Key 的值。

---

## 0. 前置确认（2 分钟）

- [ ] 当前 `develop` HEAD `684d5db`，GitHub Actions CI 双 job 全绿（后端 158 测试 / 前端 build+lint）。
- [ ] 仓库内 `deploy/codearts-build.sh` 已存在（本 PR 合入后），已本地实跑 `backend` 分支产出 jar。
- [ ] CodeArts 免费版额度可用（新账号有免费构建分钟数）。

## 1. 开通与建项（控制台，用户本人）

1. 打开 `console.huaweicloud.com` → 搜索 **CodeArts** → 开通免费版（若提示选择规格，选免费/基础版）。
2. 进入 CodeArts 控制台 → **项目** → **新建项目** → 选 **Scrum** 模板 → 项目名 `NEXUS` → 区域 `cn-north-4`。
3. 留证：项目首页截图 → `docs/evidence/cloud/codearts/20261129-v3-codearts-开通.png`。

## 2. 绑定 GitHub 代码源（控制台，用户本人）

> 关键：不要迁仓库到 CodeArts Repo（会破坏现有 PR 协作与提交记录）。

1. 项目内 → **持续交付** → **编译构建** → **新建构建任务**。
2. 代码源选 **GitHub** → 首次会跳 **GitHub 授权**，用仓库所属账号登录并授权 CodeArts 访问。
3. 仓库选 `HarmonyICT`，分支选 `develop`。
4. 留证：代码源绑定成功页截图 → `docs/evidence/cloud/codearts/20261129-v3-github-绑定.png`（截图含仓库名和分支即可，不含 token）。

## 3. 后端构建任务（控制台，用户本人）

1. 模板选 **Maven**（或空模板手动加步骤）。
2. 构建命令填**一条**（脚本已在仓库内，自动定位目录，避免工作目录填错）：

   ```
   bash deploy/codearts-build.sh backend
   ```

   - 若 CodeArts 构建环境默认工作目录不是仓库根，先在"构建步骤"里加一条 `cd $WORKSPACE`（`$WORKSPACE` 为 CodeArts 代码 checkout 根目录），再执行上面命令。
   - 运行环境需 **JDK 21**（与 GitHub Actions 一致）；Maven 用 CodeArts 自带即可。
3. 归档产物填：`nexus-backend/target/nexus-backend-0.1.0-SNAPSHOT.jar`。
4. 不要在此任务里跑 `mvn test`——后端 158 测试由 GitHub Actions 把关；CodeArts 这里只出包（赛题构建触点）。
5. 点 **保存并执行**，等构建成功。
6. 留证：构建成功页 + 产物归档截图 → `docs/evidence/cloud/codearts/20261129-v3-backend-构建.png`。

## 4. 前端构建任务（控制台，用户本人）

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
6. 留证：构建成功页截图 → `docs/evidence/cloud/codearts/20261129-v3-frontend-构建.png`。

## 5. 部署任务（控制台，用户本人）

> 部署目标就是已上线的 ECS（`1.92.144.164`），CodeArts 负责"构建→上传→重启→健康检查"，与现有 `deploy/nexus-deploy.sh` 不冲突。

1. **基础资源管理** → **主机集群** → 新建集群 → 加入 ECS 主机（用已配好的免密 SSH 私钥，凭据存 CodeArts 凭据管理，**不入库**）。
2. **持续交付** → **部署** → 新建部署应用，来源选第 3、4 步的构建任务。
3. 部署步骤（对应 `nexus-deploy.sh` 语义）：上传包 → 备份旧包 → `systemctl restart nexus-backend nexus-frontend` → 健康检查 `curl http://127.0.0.1:8080/actuator/health`。
4. **凭据注入**：ECS 上 `/etc/nexus/nexus.env`（权限 600）已是现成的，CodeArts 部署任务不要重新写凭据；如需在 CodeArts 侧引用，一律走"凭据管理"，禁止明文写入流水线脚本或仓库。
5. 留证：部署成功页截图 → `docs/evidence/cloud/codearts/20261129-v3-部署.png`。

## 6. 流水线串联（控制台，用户本人）

1. **持续交付** → **流水线** → 新建，阶段为「构建（后端+前端）→ 部署」。
2. 用流水线参数传递版本号（如 `${BUILD_NUMBER}`），保证构建与部署包一致。
3. 触发一次完整流水线，确认端到端绿。
4. 留证：流水线运行成功页截图 → `docs/evidence/cloud/codearts/20261129-v3-pipeline-验收.png`。
5. **操作录屏**（赛题硬性要求第 121 行）：录一段 1–2 分钟，从"触发 CodeArts 构建"到"构建成功 + 产物归档"，存 `docs/evidence/cloud/codearts/20261129-v3-codearts-录屏.mp4`（>50MB 按 `docs/evidence/README.md` 改外链并留校验值说明）。

## 7. 完成后回填

- [ ] 把上面 6 张截图 + 1 段录屏放进 `docs/evidence/cloud/codearts/`。
- [ ] 把 `deploy/CLOUD-OPENING-CHECKLIST.md` 第 2 节第 1 项 CodeArts 的 `☐` 改为 `☑`，并在第 5 节勾选"9 项资源开通完成"。
- [ ] 仓库提交记录即 CodeArts 辅助开发的佐证（本仓库 PR #35/#36/#37 及本轮 PR 的中文提交信息）。

## 8. 红线（不可破）

- AK/SK、密码、API Key 的**值**不截图、不回显、不入库、不进流水线文本。
- 风险结论只由规则产生（`rule_code` 可追溯），模型只做解释。
- Agent 仅 L0–L2 授权，不碰支付交易。
