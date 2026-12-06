# NEXUS · 统一 API 契约（成员 A 主笔，成员 C Review）

> 状态：阶段三集成分支现行契约（2026-11-25 补齐扩展 B 组 5 个端点）。**本文档是成员 C 前端 Mock 开发的唯一依据**，字段必须按此实现。
> 变更须经 PR 合并到 develop 后再改代码（docs/00 整合约定）。

---

## 1. 通用约定

| 项 | 约定 |
| --- | --- |
| 基础前缀 | `/api/v1` |
| 认证方式 | `Authorization: Bearer <token>`；除 `POST /auth/register`、`POST /auth/login`、健康检查外全部必需 |
| 响应包裹 | 所有接口返回 `Result<T>`：`{ "code": 0, "message": "成功", "data": ..., "timestamp": "2026-11-21T08:00:00Z" }` |
| 成功码 | `code = 0`；非 0 一律视为失败（HTTP 层业务错误也返回 200，仅系统级错误返回 5xx） |
| 时间格式 | ISO 8601 UTC，如 `2026-11-21T08:00:00Z`。**C1 拍板（2026-12-06）**：时间字段按 UTC ISO-8601 字符串口径传输与展示，前端演示期按字符串截断展示（不做本地时区转换）；全链路 seed/抽取/展示已按此口径自洽 |
| 分页请求 | `page`（从 1 开始）、`pageSize`（默认 20，最大 100） |
| 分页响应 | `data: { "records": [...], "total": 123, "page": 1, "pageSize": 20 }` |
| 字段命名 | 小驼峰；禁止前端传 `userId` 参数 —— 服务端一律从 JWT 上下文解析 |
| BIGINT 字段 | 所有 `id`/`userId`/`*Id` 字段服务端序列化为**字符串**（雪花 ID 超出 JS Number 安全整数范围，直接用数字会精度丢失），前端按 string 处理 |

### 错误码总表（与后端 `ResultCode.java` 同步维护）

| code | 含义 | 模块 |
| --- | --- | --- |
| 0 | 成功 | - |
| 10101 | 用户名或密码错误 | 认证 |
| 10102 | 用户名已存在 | 认证 |
| 10103 | 令牌无效或已过期 | 认证 |
| 10104 | 令牌已过期 | 认证。**C3 拍板（2026-12-06）**：过期与无效统一返回 10103（前端 TOKEN_EXPIRED_CODES 已兼容三码），10104 保留枚举暂不使用 |
| 10105 | 未登录或令牌缺失 | 认证 |
| 20101 | 实体不存在 | 世界模型 |
| 20102 | 事实不存在 | 世界模型 |
| 20103 | 事实状态冲突 | 世界模型 |
| 30101 | 上传文件为空 | 文件 |
| 30102 | 不支持的文件类型 | 文件 |
| 30103 | 文件超过大小限制 | 文件 |
| 30104 | 文件存储失败 | 文件 |
| 40101 | 风险记录不存在 | 风险 |
| 50101 | 任务不存在 | 任务 |
| 50102 | 任务状态流转不合法 | 任务 |
| 60101 | Agent 执行记录不存在 | Agent |
| 60102 | Agent 操作未被授权 | Agent |
| 90011 | 抽取请求缺少有效的来源 sourceId | 抽取校验 |
| 90012 | 抽取结果不符合约定 Schema | 抽取校验 |
| 90013 | 抽取谓词不在登记清单内 | 抽取校验 |
| 90001 | 请求参数不合法 | 通用 |
| 90002 | 资源不存在 | 通用 |
| 90000 | 服务器内部错误 | 通用 |

> 说明：阶段一已实现认证与健康检查接口；其余接口为 C 端 Mock 与 B/A 后续实现的契约基准。

## 2. 认证模块（阶段一已实现）

### 2.1 注册 `POST /api/v1/auth/register`

请求：
```json
{ "username": "nexus_user", "password": "passw0rd!", "nickname": "小明", "email": "user@example.com" }
```
校验：username 3-32 字符；password 8-64 字符；nickname/email 可选。

响应 `data`：
```json
{ "token": "eyJhbGciOi...", "userId": "1948xxxxxxxxxxxx", "username": "nexus_user", "nickname": "小明" }
```

### 2.2 登录 `POST /api/v1/auth/login`

请求：`{ "username": "...", "password": "..." }`
响应：同 2.1。失败：`code=10101`。

### 2.3 退出 `POST /api/v1/auth/logout`（需认证）

请求头：`Authorization: Bearer <token>`。响应：`data: null, code: 0`。服务端将 token 加入黑名单（Redis 可用时）。

## 3. 用户模块

| 接口 | 说明 |
| --- | --- |
| `GET /api/v1/users/me` | 获取当前用户资料：`{ "userId", "username", "nickname", "email", "createdAt" }` |
| `PUT /api/v1/users/me` | 更新昵称/邮箱，请求 `{ "nickname", "email" }` |

## 4. 文件上传（阶段二实现，契约先行）

### 4.1 上传资料 `POST /api/v1/sources/upload`

`multipart/form-data`：`file`（必填）。
限制：单文件 ≤ 20MB；类型限 `pdf / docx / xlsx / txt / md / png / jpg`。

响应 `data`：
```json
{ "sourceId": "1948...", "fileName": "资产证明.pdf", "mimeType": "application/pdf", "fileSize": 1048576, "status": "pending" }
```

### 4.2 抽取结果获取方式（2026-11-22 确认，异步两步，契约先定）

上传接口**只负责落库并返回 `sourceId`**，抽取由 B 的 AI 引擎后台异步完成，**不新增独立抽取结果接口**。前端获取流程：

1. `POST /api/v1/sources/upload` → 拿到 `sourceId`（`status=pending`）。
2. 轮询 `GET /api/v1/facts?sourceId=<sourceId>&status=active`（见 5.2）：有记录即抽取完成；为空则继续轮询（建议间隔 2s，超时 60s 后提示失败并检查来源详情 `status=failed`）。

约定：`sourceId` 是后端上传接口分配的雪花数字字符串，B 侧抽取流程只做透传，**禁止自造 UUID**（PR #1 review 阻塞项 1 拍板结论）。

**编排链路落地说明（2026-11-22 阶段四，A 侧 `ExtractionPipelineService`）**：上传落库后自动异步触发（无需额外接口），状态机 `pending → parsing → parsed / failed`：
1. 文本提取：txt/md 直读 UTF-8；png/jpg/pdf 走 OCR（contentBase64，page_count 由分块回填）；docx/xlsx 解析器暂缺直接置 failed；
2. AI 抽取：B 的 `ExtractionProvider`（extraction-schema v1.0），谓词经 90013 校验；
3. 实体 find-or-create：按 10.6 映射 entity_type + 归一化判重幂等复用（不触发 20104）；
4. 事实落库：confidence/factStatus/valueType/unit/normalizedValue/evidence/validFrom/validUntil 随 extra 透传（P0 拍板）；`valueType` 取值扩展为 extraction-schema 4.3 六值 `string/number/date/datetime/duration/boolean`；
5. 重抽幂等：同 sourceId 再次上传触发时由 P1-5 唯一键 + 服务层链式失效兜底；
6. 风险分析：`RiskAnalysisPipelineService` 定时接入 B 的 `RiskAnalysisProvider` 产险落库并写 `world_risk_facts` 证据关联（P1-6），幂等键 (userId, entityId, ruleCode)。

### 4.3 来源列表 `GET /api/v1/sources`

Query：`page`、`pageSize`、`status`（可选：pending/parsing/parsed/failed）。
响应 `data.records[]`：同 4.1 元素 + `createdAt`。

### 4.4 来源详情 `GET /api/v1/sources/{sourceId}`

### 4.5 来源原文下载直链 `GET /api/v1/sources/{sourceId}/download-url`（2026-11-29 新增，服务 Ask NEXUS 引用点开原文）

用途：问答引用 `type=source` 时"点开原文"统一入口。后端按存储实现决定返回形态，**前端只需 `window.open(data.url)`**，不必区分云上/本地。

响应 `data`：
```json
{
  "sourceId": "1948...",
  "provider": "huawei-obs",
  "url": "https://<bucket>.obs.<region>.myhuaweicloud.com/1/202611/<uuid>.pdf?AccessKeyId=...&Expires=...&Signature=...",
  "expiresAt": "2026-11-29T11:30:00Z"
}
```

| 字段 | 说明 |
| --- | --- |
| `provider` | `huawei-obs`：`url` 为 OBS **预签名 GET 直链**，短时效（默认 10 分钟，上限 1 小时），免 JWT 可直接打开；`local`：`url` 为后端相对路径 `/api/v1/sources/{sourceId}/content`，需带 JWT（`fetch` 后 blob 打开），`expiresAt` 为 `null` |
| `expiresAt` | 直链失效时间（ISO 8601）；过期后前端重新调用本接口取新链接即可 |

约定：
1. 归属校验与 4.4 同口径：`sourceId` 不属于当前用户 → `90002`，不泄漏资源是否存在。
2. 预签名 URL 内含 AK 标识与派生签名，**禁止写入日志、禁止落库、禁止回传给非归属用户**；只走响应体一次性下发。
3. 该接口不改既有 `GET /{sourceId}/content` 的行为（流式下载保留作回退）。

## 5. 世界模型 CRUD

### 5.1 实体

| 接口 | 说明 |
| --- | --- |
| `POST /api/v1/entities` | 创建：`{ "entityType": "asset", "name": "XX基金", "attributes": "{\"amount\":50000}" }`（attributes 为 **JSON 字符串**，见下方说明） |
| `GET /api/v1/entities` | 分页：`page/pageSize/entityType(可选)/keyword(可选，按 name 模糊)` |
| `GET /api/v1/entities/{id}` | 详情 |
| `PUT /api/v1/entities/{id}` | 更新 name/attributes |
| `DELETE /api/v1/entities/{id}` | 逻辑删除 |

响应 `data`（实体）：
```json
{ "id": "1948...", "entityType": "asset", "name": "XX基金", "attributes": "{\"amount\":50000}", "createdAt": "...", "updatedAt": "..." }
```
`entityType` 取值：`person / asset / event / document / org`。
**`attributes` 类型说明（2026-11-22 与前端对齐）**：实体扩展属性以 **JSON 字符串**（非对象）传输与存储（TEXT 列，见 database-design.md 设计原则 6——H2/PG 双端 DDL 统一）。前端取值需 `JSON.parse(attributes)`，提交需 `JSON.stringify(...)`；`attributes` 为 `{}` 或非对象 JSON（如数组）也合法。
**实体判重说明（P1-7 拍板，2026-11-22 联调）**：`POST /api/v1/entities` 判重前对 `name` 做统一归一化（trim 含全角空格 → NFKC 全/半角 → 折叠空白 → 英文小写），同 `userId + entityType + 归一化名` 已存在 active 实体时返回 `20104 同类型实体名称已存在`。归一化仅用于比对，`name` 仍存原始展示名；不做中文繁简转换。错误码 20104 已入统一错误码表。

### 5.2 事实

| 接口 | 说明 |
| --- | --- |
| `POST /api/v1/facts` | 创建：`{ "subjectId", "predicate": "monthly_income", "objectValue": "12000", "sourceId"(可选), "validFrom"(可选), "validUntil"(可选，证书类事实到期时间，CERT_EXPIRY_30D 规则依赖), "valueType"(可选), "unit"(可选), "normalizedValue"(可选), "evidence"(可选), "confidence"(可选，0-1，抽取写入必传，人工录入缺省 1.0), "factStatus"(可选，confirmed/inferred/unverified，抽取写入必传，人工录入缺省 confirmed) }`。**P0 拍板（2026-11-22 联调）**：抽取写入须显式携带 confidence/factStatus 落库，不再服务端硬编码；带 sourceId 的重复抽取自动链式失效旧 active 行（upsert 语义，P1-5 拍板） |
| `GET /api/v1/facts` | 分页：`page/pageSize/subjectId(可选)/predicate(可选)/sourceId(可选)/status(默认 active)`；`sourceId` 为抽取结果轮询入口（见 4.2） |
| `GET /api/v1/facts/{id}` | 详情 |
| `GET /api/v1/facts/{id}/history` | 事实历史版本：以 `(userId, subjectId, predicate)` 为链取全部版本（含 superseded/retracted），按创建时间倒序；`data` 为数组（非分页结构） |
| `PUT /api/v1/facts/{id}` | 更新 objectValue：旧事实置 superseded，新事实落库（链式失效） |
| `DELETE /api/v1/facts/{id}` | 撤回：status 置 retracted |

响应 `data`（事实）：
```json
{ "id": "1948...", "subjectId": "1948...", "predicate": "monthly_income", "objectValue": "12000",
  "valueType": "number", "unit": "元", "normalizedValue": "12000", "evidence": "每月工资流水 12000 元",
  "sourceId": "1948...", "confidence": 0.92, "validFrom": "...", "validUntil": null, "status": "active",
  "factStatus": "confirmed", "createdAt": "...", "updatedAt": "..." }
```
`confidence` 0-1；`status` 取值：`active / superseded / retracted`；`factStatus` 取值以 B 主笔的 `extraction-schema.md` 为准（`confirmed / inferred / unverified`）；`valueType` 取值：`string / number / date / datetime / duration / boolean`（与 `extraction-schema.md` 4.3 一致）。

`GET /api/v1/facts/{id}/history`（扩展 B 组）响应 `data` 为同结构事实数组：
```json
[ { "id": "1948...", "predicate": "subscription_renewal_at", "objectValue": "2026-12-01", "status": "superseded" },
  { "id": "1948...", "predicate": "subscription_renewal_at", "objectValue": "2026-12-15", "status": "active" } ]
```
越权或不存在返回业务码 `20102 事实不存在`（HTTP 200，无 data）。

### 5.3 事件

| 接口 | 说明 |
| --- | --- |
| `POST /api/v1/events` | `{ "entityId"(可选), "eventType": "career", "title": "入职A公司", "description", "occurredAt", "sourceId"(可选) }` |
| `GET /api/v1/events` | 分页：`page/pageSize/eventType(可选)/entityId(可选)`，按 occurredAt 倒序 |

`eventType` 取值：`education / career / asset / health / contract / other`。

## 6. 风险列表（阶段三实现）

| 接口 | 说明 |
| --- | --- |
| `GET /api/v1/risks` | 分页：`page/pageSize/level(可选)/status(默认 open)/riskType(可选)` |
| `GET /api/v1/risks/{id}` | 详情（含相关事实快照） |
| `PUT /api/v1/risks/{id}/acknowledge` | 确认风险：status → acknowledged |
| `PUT /api/v1/risks/{id}/resolve` | 解决风险：status → resolved |
| `POST /api/v1/risks/scan` | 手动触发一次全量规则扫描（同步返回），用于演示/联调跳过 60s 定时周期；风险仍只能由规则引擎产生，此接口不创建自定义风险 |
| `GET /api/v1/risks/trend` | 近 N 天风险趋势（快照数据）：`days` 默认 7、≤0 回退 7、上限 30；缺失日期补 0，保证折线连续；按日期升序 |
| `POST /api/v1/risks/snapshots/demo-history` | **仅 `local` profile 存在**（prod 不注册该 Bean，返回 404）：为当前用户合成近 N 天历史快照用于演示，`days` 默认 14、上限 30 |

响应 `data`（风险）：
```json
{ "id": "1948...", "riskType": "cert_expiry", "level": "high", "title": "PMP证书 30 天内到期",
  "description": "证书于 2027-01-20 到期", "entityId": "1948...", "ruleCode": "CERT_EXPIRY_30D",
  "status": "open", "createdAt": "...", "updatedAt": "..." }
```
`level`：`low / medium / high`（2026-11-22 由 mid 统一为 medium，前端按 medium 实现无需改动）；`status`：`open / acknowledged / resolved`。

### 6.1 手动扫描与趋势（扩展 B 组）

`POST /api/v1/risks/scan` 响应 `data`：
```json
{ "created": 2 }
```
`created` 为本轮新增风险条数；扫描同时按用户写入今日风险快照（同日 upsert）。

`GET /api/v1/risks/trend?days=14` 响应 `data`（数组，非分页）：
```json
[ { "date": "2026-11-12", "openCount": 5, "highCount": 2, "mediumCount": 2, "lowCount": 1 },
  { "date": "2026-11-13", "openCount": 4, "highCount": 1, "mediumCount": 2, "lowCount": 1 } ]
```
`date` 为 `yyyy-MM-dd`（UTC），各计数字段为当日 `open` 风险快照值。

`POST /api/v1/risks/snapshots/demo-history?days=14` 响应 `data`（仅 local）：
```json
{ "days": 14, "inserted": 13, "skippedExisting": 0, "baseOpen": 1 }
```
幂等语义：已有快照的日期跳过，当日以真实扫描结果 upsert，不覆盖真实数据。云端 RDS 使用每日定时任务累积的真实快照，**不要调用此端点**；演示前改用 `scripts/seed-demo.ps1` 走真实上传→扫描链路。

## 7. 任务模块（阶段三实现）

| 接口 | 说明 |
| --- | --- |
| `POST /api/v1/tasks` | `{ "title", "description"(可选), "priority": 0, "dueDate"(可选), "sourceType"(默认 manual), "riskId"(可选), "relatedFactId"(可选) }`；`relatedFactId` 为来源事实溯源（Agent 基于事实派生任务场景，须存在且属于当前用户，否则 `20102`） |
| `GET /api/v1/tasks` | 分页：`page/pageSize/status(可选)/sourceType(可选)`，优先按 dueDate 升序 |
| `GET /api/v1/tasks/{id}` | 详情 |
| `PUT /api/v1/tasks/{id}` | 更新 title/description/priority/dueDate |
| `PUT /api/v1/tasks/{id}/status` | 状态流转：`{ "status": "done" }`；合法流转见下表 |
| `DELETE /api/v1/tasks/{id}` | 删除 |

`status` 合法流转：`todo → in_progress → done`；`todo/in_progress → cancelled`；非法流转返回 `50102`。
`priority`：0 普通 / 1 重要 / 2 紧急；写入接口 `sourceType`：`manual / risk / agent`。**C4 拍板（2026-12-06）**：API 层不开放 `extracted`（抽取来源的事实走抽取管线而非任务创建），DDL CHECK 随 P2 批次收紧为 3 值并同步 schema.sql / init-postgres.sql / migration。
任务响应含 `riskId` / `relatedFactId`（溯源字段，可能为 null）。

## 8. Agent 执行记录（阶段三实现）

| 接口 | 说明 |
| --- | --- |
| `POST /api/v1/agent/runs` | 发起执行：`{ "intent": "整理本月资产变动", "triggerType": "manual" }` |
| `GET /api/v1/agent/runs` | 分页：`page/pageSize/status(可选)` |
| `GET /api/v1/agent/runs/{id}` | 详情：含 summary、操作日志列表 |
| `POST /api/v1/agent/runs/{id}/execute` | 触发执行编排（异步），立即返回 run 当前快照 |
| `POST /api/v1/agent/runs/{id}/authorize` | L2 操作授权：`{ "logIds": ["1948..."], "approve": true }` |
| `POST /api/v1/agent/runs/{id}/revoke` | **P1-2 新增**：撤销已成功执行的动作，`{ "logId": "1948..." }` |

响应 `data`（run）：
```json
{ "id": "1948...", "triggerType": "manual", "intent": "整理本月资产变动", "status": "running",
  "summary": null, "startedAt": "...", "finishedAt": null }
```
`status` 枚举：`running / succeeded / failed / cancelled`（**无 waiting_auth 状态**）。
**"待授权"判定（2026-11-22 与前端对齐）**：由前端从操作日志推导——日志满足 `level === "L2" && result === "pending" && authorized === false` 即视为待授权，展示授权入口；授权通过（`authorize approve=true`）后后端立即真实执行，前端应刷新 run 详情与任务列表。

**P1-2 Agent 闭环（2026-11-30）**：

| 项 | 口径 |
| --- | --- |
| 执行幂等 | 授权触发执行时后端以原子条件更新抢占（`result: pending → executing`），**并发/重复点击授权不会产生重复任务**；抢不到的请求静默跳过 |
| `result` 枚举扩展 | `pending / executing / success / failure / denied / reverted`（新增 `executing`、`reverted`） |
| 撤销 `POST .../revoke` | 仅 `result === "success"` 可撤销；`create_task` → 任务置 `cancelled`；`update_fact` → supersede 链回退（新事实封口、旧事实复活，历史行保留可追溯）；`create_event` 无软删能力暂不支持（返回参数错误）；越权 logId 返回 `AGENT_PERMISSION_DENIED` |
| before/after 审计 | `update_fact` 执行时前后值写入 `payload.audit.beforeValue/afterValue`；撤销人写入 `payload.audit.revokedBy/revokedAt`；授权人已在 `authorizedBy/authorizedAt` |

响应 `data`（操作日志，嵌套于 run 详情）：
```json
{ "id": "1948...", "actionType": "create_task", "level": "L2", "targetType": "task",
  "targetId": null, "payload": "{\"title\":\"更新基金定投比例\"}", "result": "pending",
  "authorized": false, "createdAt": "..." }
```
**`payload` 类型说明（2026-11-22 与前端对齐）**：操作载荷以 **JSON 字符串**（非对象）传输（TEXT 列），前端展示需 `JSON.parse(payload)`。`targetId`：新建类动作为 `null`（如 create_task 执行成功后回填新任务 id）；授权通过后由后端动作执行器回填。

## 9. 聚合视图模块（阶段三新增：资产中心 / 情报中心）

只读聚合接口：不产生新数据，仅对世界模型（实体/事实/事件）、风险、任务、Agent 执行做重排展示。

### 9.1 资产中心

| 接口 | 说明 |
| --- | --- |
| `GET /api/v1/assets` | 资产台账（实体分页 + 关联 active 事实聚合）：`page/pageSize/entityType(可选)/keyword(可选)` |
| `GET /api/v1/assets/summary` | 汇总：总资产数、按类型统计、价格类事实求和、未关闭风险数 |

响应 `data`（资产条目）：
```json
{ "id": "1948...", "entityType": "asset", "name": "联想笔记本",
  "attributes": "{\"brand\":\"Lenovo\"}", "createdAt": "...",
  "facts": [ { "factId": "1948...", "predicate": "price", "objectValue": "5499",
               "valueType": "number", "unit": "CNY", "normalizedValue": "5499", "validUntil": null } ] }
```
价格汇总口径：`predicate ∈ {price, cost, amount, budget, total, monthly_price, renewal_price, unit_price}` 的事实，优先取 `normalizedValue`，解析失败的跳过；`valueUnit` 取出现最多的单位（众数）。

### 9.2 情报中心

| 接口 | 说明 |
| --- | --- |
| `GET /api/v1/intel/summary` | 汇总：未关闭风险（按等级分布）、近 7 天事件、待办任务（todo/in_progress）、近 7 天 Agent 执行 |
| `GET /api/v1/intel/feed` | 统一情报流：`page/pageSize/type(all|risk|event|agent)/days(1-90，默认 30)`，按时间倒序合并分页 |

响应 `data`（summary）：
```json
{ "openRiskCount": 3, "riskByLevel": { "high": 1, "medium": 2 },
  "recentEventCount": 5, "pendingTaskCount": 4, "recentAgentRunCount": 2 }
```
响应 `data`（feed 条目）：
```json
{ "type": "risk", "refId": "1948...", "title": "订阅即将续费", "description": "...",
  "level": "medium", "status": "open", "occurredAt": "..." }
```
`type` 枚举：`risk / event / agent`；`level` 仅风险条目有值；`occurredAt` 取各来源业务时间（风险 created_at / 事件 occurred_at / Agent started_at）。

### 9.3 世界模型健康度（扩展 B 组）

| 接口 | 说明 |
| --- | --- |
| `GET /api/v1/dashboard/health-score` | 健康度综合分（0-100，纯规则可解释），前端驾驶舱环形仪表消费 |

响应 `data`：
```json
{ "score": 78, "level": "good",
  "dimensions": [
    { "key": "freshness", "label": "数据新鲜度", "score": 40, "max": 40, "detail": "最近 2 天内有新事实沉淀" },
    { "key": "risk", "label": "风险状况", "score": 28, "max": 40, "detail": "未解决风险 3 条（高 1 / 中 1 / 低 1）" },
    { "key": "task", "label": "任务完成", "score": 10, "max": 20, "detail": "近 30 天任务完成 1/2" }
  ] }
```
评分口径：数据新鲜度 40 分（7 天内满分、30 天外 0 分、中间线性衰减）+ 风险状况 40 分（high 扣 10 / medium 扣 5 / low 扣 2，下限 0）+ 任务完成 20 分（近 30 天 done 占比，无任务给 10 分基准）。
`level` 枚举：`excellent`(≥85) / `good`(≥70) / `attention`(≥50) / `critical`(<50)；`dimensions` 顺序固定为 freshness → risk → task。

## 10. 附录

### 10.1 健康检查（C 联调探活用）

- `GET /actuator/health`：`{ "status": "UP" }`（免认证）。
- `GET /api/v1/health`：业务级健康检查（免认证，返回服务名与当前认证用户）。

### 10.2 C 端 Mock 开发提示

1. 统一按 `Result<T>` 包裹解析；`code !== 0` 走错误提示分支。
2. Mock 数据须放入独立 mock 文件并标注（规范 3.3），禁止散落在组件里。
3. 时间字段一律按 ISO 8601 解析展示。
4. 契约问题（字段缺失/语义不明）在群里提出，走 PR 修改本文档，不要自行假设字段。

### 10.3 已实现端点补录（2026-11-25，来源 `docs/HANDOVER.md` 第 2 节）

以下五个端点已实现并在 E2E 回归中实跑验证，此前未纳入上文分模块清单，现补录；均沿用 `Result<T>` 包裹与 JWT 认证：

| 接口 | 说明 | 关键约定 |
| --- | --- | --- |
| `GET /api/v1/dashboard/health-score` | 健康度综合分 | 新鲜度 40 + 风险 40 + 任务 20 加权；驾驶舱环形仪表 |
| `GET /api/v1/risks/trend?days=14` | 近 N 天风险等级分布趋势 | 数据源 `risk_snapshots` 每日快照（同日 upsert，缺失日期补 0）；`days` 默认 7、上限 30；情报中心 ECharts 折线 |
| `GET /api/v1/facts/{id}/history` | 事实 supersede 链版本回溯 | 链式失效保留的全部版本按时间倒序；世界模型「历史」展开 |
| `POST /api/v1/risks/scan` | 手动触发一次全量风险扫描 | 免等 60s 定时；返回 `data: { "created": <本轮新增风险数> }`；前端「立即扫描」 |
| `POST /api/v1/risks/snapshots/demo-history?days=14` | 演示快照注入 | 仅 `local` profile（`DemoSnapshotController` 标注 `@Profile("local")`），**prod 无此端点**；`days` 默认 14、上限 30，幂等（已有快照日期跳过，不覆盖真实数据） |
---

## 11. Ask NEXUS 资料问答（最终版冲刺 P0-1，2026-11-29）

> 契约以 `docs/final-version-sprint.md` 第 1 节为冻结口径，本节补充实现约定供 C 端联调。需 JWT 认证，沿用 `Result<T>` 包裹。

### 11.1 提问 `POST /api/v1/ask`

请求体：

```json
{ "question": "我的笔记本保修什么时候到期？" }
```

- `question` 必填，1–500 字；为空/超长返回 `90001`；未登录 `401`。

响应 `data`（严格四字段；示例为字段示意，id 取值与真实输出见 `nexus-ai/ACCEPTANCE-RECORD.md` 第 9 节）：

```json
{
  "answer": "你的笔记本保修到期日是 2027-06-01[1]。",
  "confidence": 0.86,
  "citations": [
    { "type": "fact", "id": "123", "snippet": "warranty_until=2027-06-01",
      "sourceId": "45", "sourceName": "warranty-invoice.pdf" }
  ],
  "retrievedAt": "2026-11-30T10:00:00Z"
}
```

| 字段 | 约定 |
| --- | --- |
| `answer` | 模型基于证据生成；文本中的 `[n]` 对应 `citations[n-1]`（n 从 1 起），前端渲染为可点引用 |
| `confidence` | 0–1 两位小数；由证据相关度与事实置信度计算，不取模型自报值；无引用时为 `0.0` |
| `citations[].type` | `fact` / `event` / `source`（source 为原文分片）；最多 5 条 |
| `citations[].id` | fact → 事实 id；event → 事件 id；source → 分片 id（分片无独立查询接口，跳转用 `sourceId`） |
| `sourceId` / `sourceName` | 人工录入的事实为 `null`；id 为字符串，与其他接口一致（Long 序列化为字符串防 JS 精度丢失） |
| `retrievedAt` | ISO 8601 UTC 秒级 |

引用跳转：`fact` → `GET /api/v1/facts/{id}`；`event` → `GET /api/v1/events/{id}`；`source` → `GET /api/v1/sources/{sourceId}`（原文内容 `.../content`）。

### 11.2 三种状态（对应 C-3 空/错/加载态）

| 状态 | 识别方式 | 表现 |
| --- | --- | --- |
| 无证据 | `citations` 为空且 `answer` 为「资料中没有找到相关内容。」 | `confidence=0.0`；模型判定证据不足时同样走此形态，不编造 |
| MaaS 降级 | 响应头 `X-Nexus-Ask-Degraded: true` | 响应体结构不变，`answer` 为「当前为资料摘要模式（模型服务暂不可用）…」+ 证据列表，仍带引用 |
| 接口失败 | `code != 0`（如 `90000`） | 前端按通用错误处理 |

### 11.3 实现要点（A-4 / A-5 / B-1 / B-2）

- 检索只按服务端上下文的 `user_id` 召回：`world_facts`（active）+ `world_events` + `source_chunks`；实体名包含匹配 + 关键词 `UPPER(col) LIKE UPPER(...)`（ILIKE 等价写法，H2/PG 通用），不依赖中文分词插件。
- 重排：词面相关性打分恒可用；候选 ≥ 6 条且 MaaS 可用时再调一次 `ask-rerank` 模板做语义重排，失败自动回退词面顺序。
- 回答生成用 `ask-answer` 模板；模型输出中无任何有效证据编号时丢弃输出改走模板（无引用不输出结论）。
- 配置：`nexus.ai.ask.rerank-enabled`（默认 `true`，现场可关）、`top-k`（5）、`rerank-min-candidates`（6）、`rerank-candidate-limit`（12）、`answer-temperature`（0.2）。
---

## 12. 主动简报 + 决策推演升级（最终版冲刺 P1-1，2026-11-30）

> 契约以 `docs/final-version-sprint.md` 第 1 节 P1-1 为冻结口径。需 JWT 认证，沿用 `Result<T>` 包裹。红线：简报/推演结论与 `rule_code` 由规则给出，模型只做语言组织（当前为模板版，B 侧 MaaS 组织后续接入，结论不经过模型）。

### 12.1 主动简报 `GET /api/v1/briefing?type=daily|weekly`

| 参数 | 约定 |
| --- | --- |
| `type` | `daily`（默认）/ `weekly`；其他值返回 `90001` |
| `refresh` | `true` 时忽略缓存强制重算（前端「刷新」按钮），默认 `false` |

数据聚合口径（全部 `user_id` 隔离）：

| 来源 | ruleCode | 优先级 |
| --- | --- | --- |
| 未解决风险 `world_risks`（level 倒序，最多 5 条） | 风险自带 `rule_code` | high/medium/low |
| 任务截止 `tasks`（`due_date <= 今天`，daily；`<= 今天+7`，weekly；状态 todo/in_progress） | 逾期 `TASK_OVERDUE`（high）、今日 `TASK_DUE_TODAY`（medium）、本周 `TASK_DUE_7D`（medium） | — |
| 即将到期事实 `world_facts.valid_until`（daily 7 天 / weekly 30 天窗口内，active） | predicate 含 `subscription` → `SUBSCRIPTION_EXPIRY_7D`；含 `warranty` → `WARRANTY_EXPIRY_30D` | medium |

- 与已有未解决风险重复的 `(entityId, ruleCode)` 事实不再重复高亮。
- `certificate` 类到期由规则引擎 `CERT_EXPIRY_30D` 覆盖，不在事实高亮中重复。
- 缓存 30 分钟（`daily`/`weekly`/用户三维独立），`refresh=true` 或 TTL 过期后重算。
- 无任何命中时 `highlights` 为空数组、`summary` 为 all-clear 文案。

响应 `data`：

```json
{
  "type": "daily",
  "generatedAt": "2026-11-30T10:00:00Z",
  "summary": "今天共有 3 项需要关注：1 条高风险，2 条风险事项。请优先处理高风险项。",
  "highlights": [
    { "ruleCode": "CERT_EXPIRY_30D", "level": "high", "title": "证书「前端工程师证书」30 天内到期",
      "advice": "证书事实（certificate_valid_until）将于 ... 到期，建议尽快办理续期。",
      "evidence": [ { "factId": "123", "snippet": "certificate_valid_until=2026-12-20" } ] }
  ]
}
```

### 12.2 决策推演扩展 `POST /api/v1/decision/simulate`

请求体不变：`{ "entityId": 12, "scenario": "cancel" }`。`scenario` 扩展为四值：

| scenario | 口径 |
| --- | --- |
| `cancel` / `keep` | 原有行为不变（兼容） |
| `delay_goal` | 前 3 个月支出归零、第 4 个月起恢复扣费；引入假设风险 `SIM_DELAY_COVERAGE_GAP`（medium）；`monthlySaving = price × 3` |
| `increase_budget` | 需实体存在 `budget_limit` 事实（缺失返回 `90001`）；预算上限上调 20%，消除预算类风险（`riskType=budget` 或 ruleCode 含 `BUDGET`），月支出不变、`monthlySaving=0` |

响应 `data` 新增字段（旧字段全部保留）：

```json
{
  "before":  { "monthlyCost": 30, "riskCount": 2 },
  "after":   { "monthlyCost": 0,  "riskCount": 0 },
  "monthlySaving": 360,
  "risksRemoved": 2,
  "timeline": [ { "date": "2026-11-30", "event": "执行退订，停止扣费，2 条未决风险随之消除" } ]
}
```

- `before.riskCount` / `after.riskCount`：该实体名下未决风险数（推演前 / 推演后，含假设性风险增减）。
- 假设性风险以 `SIM_*` 前缀标记（`SIM_KEEP_RENEWAL_30D`、`SIM_KEEP_BUDGET_OVER`、`SIM_DELAY_COVERAGE_GAP`），不落库。
- 只读沙盘：不落库、不产生真实风险记录（与原口径一致）。
