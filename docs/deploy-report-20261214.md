# NEXUS 华为云重新部署完成报告（2026-12-14）

> 依据《REDEPLOY-FROM-ZERO.md》从零执行，截至 12-14 17:50 部署主体全部完成，全链路验收通过。
> 演示地址：前端 `http://1.92.113.135:3000` ｜ 后端 `http://1.92.113.135:8080`
> 演示账号：`e2e-demo` / `E2eDemo#2026`
> 距初赛硬截止（12-15 18:00）余量约一天。

---

## 一、总体结论

| 项 | 状态 |
| --- | --- |
| 云资源开通（EIP/ECS/RDS/Redis/OBS/MaaS/OCR） | ✅ 全部就绪 |
| 前后端构建 + 上传 + systemd 启动 | ✅ 公网可达 |
| `pre-demo` 一键自检 | ✅ **16/16 全过，0 告警 0 失败** |
| 演示数据（seed） | ✅ facts=9 / entities=3 / events=3 / tasks=1 / risks=3 |
| 前端实际渲染验证 | ✅ 驾驶舱首页正常（「驾驶舱 · NEXUS」） |
| 待办 | ⚠️ 3 个文件的代码修复未走 PR；演示结束需关停按需资源 |

---

## 二、云资源清单（区域 cn-north-4）

| 资源 | 名称 | 规格/地址 | 计费 | 说明 |
| --- | --- | --- | --- | --- |
| EIP | — | `1.92.113.135`，5 Mbit/s | 按流量 | 已绑 ECS，3000/8080 直连，不启 nginx |
| ECS | `nexus-ecs` | FlexusX 2v4g / 80G / Ubuntu 22.04，私有 IP `192.168.0.247` | 按需 | Java 21.0.13 + Node 22.24.0 已装 |
| RDS | `nexus-rds` | PostgreSQL **16.16**，单机 2v4g/40G，`192.168.0.249:5432` | 按需 ~¥0.4/h | 库 `nexus`，15 张表建表完成 |
| Redis | `nexus-redis` | DCS 16GB 主备，6379 | 按需 ~¥2.3/h | 同 VPC（vpc-default）内网连通 |
| OBS | `nexus-demo-20261214` | 私有桶 / 多AZ / 标准存储 | 按用量 | 历史桶已丢失，走降级方案重建 |
| MaaS | `nexus-key` | GLM-5.3，`https://api.modelarts-maas.com/v2/chat/completions` | 按 token | API 实测 200 |
| OCR | IAM 用户 `nexus-ocr` | OCR FullAccess（区域级 cn-north-4） | — | 密码鉴权换 token 调用 |

**凭据与权限治理**（符合红线：密钥零入库）：

- OBS 走专用 IAM 用户 `nexus-obs` → 用户组 `nexus-obs-group`（**OBS OperateAccess**，全局服务资源），不继承 admin；
- OCR 走专用 IAM 用户 `nexus-ocr` → 用户组 `nexus-ocr-group`（**OCR FullAccess**，仅 cn-north-4 项目）；
- 全部真实凭据只写入 ECS `/etc/nexus/nexus.env`（600 权限），systemd `EnvironmentFile` 读取；未入库、未提交、未在日志回显。

---

## 三、安全组与网络口径

| 安全组 | 放行 | 备注 |
| --- | --- | --- |
| ECS `Sys-WebServer` | 22/80/443 原有 + **新增 3000,8080**（源 0.0.0.0/0） | 演示公网直连端口 |
| RDS `default` | **新增 5432**（源 `192.168.0.247/32` 仅 ECS 内网） | 添加时"优先级"必填，留空会被**静默拒绝**（踩坑） |

---

## 四、部署过程关键问题与解决（附证据）

### 1. 环境事实与文档假设的偏差（部署前核查纠正）

| 文档假设 | 实际情况 | 处理 |
| --- | --- | --- |
| OBS 桶保留含 dump | 桶列表为空，历史数据副本丢失 | 按预案降级：`init-postgres.sql` 建表 + seed 重跑 Demo 数据 |
| ECS 已删除 | ECS+EIP 已于当日 15:05 重建 | 直接复用，省一笔开通费 |
| DCS Redis "1GB 起" | 华为云 DCS 最小规格 16GB 主备 | 按 16GB 开通，按需计费控制成本 |
| RDS 版本须与删库前一致 | dump 丢失走降级，版本约束解除 | 选 PostgreSQL 16 主流稳定版 |

### 2. Windows → Linux CRLF 污染（隐蔽 bug）

- **现象**：env 文件从 Windows 传到 ECS 后，变量值尾部带 `\r`，MaaS URL 拼接成 `https://api.modelarts-maas.com\r/v2/...`，Java 调用全部失败（HTTP=000）。
- **证据**：`od -c` 显示行尾为 `\r \n`；`source` 后变量值末尾带回车。
- **修复**：`sed -i "s/\r$//"` 清除 + 重启后端。**规约：任何 Windows→Linux 传输的配置/脚本必须去 CRLF。**

### 3. MaaS 推理模型（GLM-5.3）抽取链路调优（核心攻坚）

| 轮次 | 现象 | 根因 | 修复 |
| --- | --- | --- | --- |
| ① | 抽取卡 180s 超时 | 代码未设 `max_tokens`，推理模型持续生成直至超时 | payload 加 `max_tokens`（可配置），读超时提至 180s |
| ② | "响应缺少 message.content" | GLM-5.3 把全部 token 花在 `reasoning_content` | content 为空时回退 reasoning 并提取 JSON 块 |
| ③ | 仍超时 | token 上限过低 | `NEXUS_AI_MAAS_MAXTOKENS=8192` |
| ④ | "缺少 facts 数组" | **98 行复杂 schema prompt 触发模型无限推理**：实测 reasoning 高达 30535 字符、content 为空 | **精简 extraction.md prompt（决定性修复）**，curl 实测 content 4632 字符、facts_count=7 |

### 4. seed 脚本时序问题

- seed 内置的 `POST /api/v1/risks/scan` 在异步抽取完成前执行，得到 0 条风险；抽取 `parsed` 后**手动补触发一次扫描**，成功生成 3 条风险（订阅到期 19 天/4 天、订阅支出超预算 116%）。
- **后续建议**：seed 脚本把风险扫描改为轮询等待抽取完成后再触发。

---

## 五、未提交的代码修复（develop 工作区，已验证生效，待走 PR）

| 文件 | 改动 |
| --- | --- |
| `nexus-backend/.../ai/config/AiProperties.java` | Maas 配置新增 `maxTokens`（默认 2000） |
| `nexus-backend/.../ai/llm/MaasLlmProvider.java` | payload 增加 `max_tokens`；`parseResponse` 在 content 为空时回退 `reasoning_content` 并提取 JSON 块 |
| `nexus-backend/src/main/resources/ai/prompts/extraction.md` | 精简抽取 prompt（核心修复，见上表④） |

- 当前生效方式：本机构建 jar → 上传 ECS 运行；**develop 源码未 commit、未推送**。
- 按协作规约需走 PR 合入 develop（提交信息建议：`[B] fix: MaaS 推理模型抽取适配（max_tokens/reasoning 回退/精简 prompt）`）。

---

## 六、演示数据现状

| 项 | 数量/值 |
| --- | --- |
| 源文件 source | `parsed`（上传→OCR/原文分片→MaaS 抽取全链路打通） |
| 事实 facts | 9 |
| 实体 entities | 3 |
| 事件 events | 3 |
| 任务 tasks | 1 |
| 风险 risks | 3（订阅到期 19 天 / 4 天；订阅支出超月度预算 116%） |

演示链路可用：登录 → 驾驶舱 → 上传 → 抽取 → 风险扫描 → Agent 授权执行。

---

## 七、待办与风险

| 优先级 | 事项 | 责任 |
| --- | --- | --- |
| P0 | 演示结束后**关停按需资源**（Redis ~¥2.3/h + RDS ~¥0.4/h + ECS），避免过夜扣费 | 全员知悉，演示负责人执行 |
| P0 | 3 个代码修复文件走 PR 合入 develop，避免工作区丢失 | 提交人确认后由 B 线收口 |
| P1 | seed 脚本改造：风险扫描等待抽取完成后再触发（当前需手动补扫） | B 线 |
| P1 | 演示前重跑 seed 刷新数据（H2→PG 已持久化，但重跑可保证最新口径） | 演示负责人 |
| P2 | 历史数据已确认丢失（OBS dump 无备份），如有备份来源请及时指出 | 全员 |

---

## 八、成本账

- 账户充值 ¥50 + 代金券 ¥20，当前花费：RDS+Redis 按需合计 ~¥2.7/h，演示 3 小时约 ¥8~10；
- **关停顺序建议**：演示结束 → ECS 停机（保留系统盘）→ RDS/Redis 退订或停止计费（按需实例停止后即不再计费存储以外费用，以控制台为准）。
