# NEXUS · 最终版冲刺方案（2026-11-29 ~ 12-15）

> 定位：系统已能在云上完整跑通闭环，但**还不够"AI 创新应用"**。本方案不是收尾清单，而是最后 16 天的能力冲刺——把"能演示"升级为"让评委觉得是真·AI 管家"。
> 硬截止：初赛作品上传 **2026-12-15 18:00**。排期 12 天 + 4 天缓冲。
> 执行依据：本文件取代 `docs/competition-roadmap.md` 第四节作为最终版执行口径；技术约定沿用 `docs/api-specification.md`、`docs/database-design.md`、`docs/04-代码规范.md`。
> 协作规约：全部走 PR 合 `develop`；提交信息 `[A]/[B]/[C] type: 中文描述`；重大改动先出方案再写代码；合并后不扩大范围。

---

## 0. 现状与目标

**已具备（不用重做）**
- 云上闭环：上传 → OCR/MaaS 抽取 → 事实/实体/事件落库 → 规则产险 → Agent L1/L2 授权执行
- 9 个前端路由、158 后端测试、CI 双 job 全绿、公网 Demo 可访问
- RDS/Redis/OBS/MaaS/OCR 真实云资源、CodeArts 构建与录屏证据、GitHub 开源合规

**要补的短板**
- 系统是"被动展示型"，缺少**对话能力**——评委问一句"我的保修什么时候到期"，系统答不上来
- 只"发现风险"，不"主动汇报"、不"量化决策收益"
- 规则写死在代码里（`RiskRuleEngine.java` 已有 TODO），Agent 授权缺幂等/撤销/可视化审计
- `ObsStorageProvider.java` 的预签名 URL/生命周期仍是 TODO（2026-11-29 已由 v2/cloud W-1 提前消化：`presignDownload` + `GET /sources/{id}/download-url` + `deploy/OBS-LIFECYCLE.md`，待桶开通后下发）

**最终版北极星**
让评委在 5 分钟内看到三件事：**能对话、能主动、能算账**。

---

## 1. 三项核心能力（按优先级）

### P0-1 · Ask NEXUS：资料问答（D1–D3）

自然语言问个人资料，回答**必须带来源引用**；无证据就明说不知道，不允许模型编造。

| 项 | 内容 |
| --- | --- |
| 用户价值 | 从"翻列表找信息"变成"直接问"，最直观的 AI 创新点 |
| 云触点 | MaaS 生成 + RDS 检索 + OBS 原文片段 |
| 红线 | 只基于检索到的用户自己的事实/事件/来源作答；`user_id` 严格隔离；每条回答附引用 |

**API 契约（新增）**

```
POST /api/v1/ask
body: { "question": "我的笔记本保修什么时候到期？" }
resp: {
  "answer": "你的笔记本保修到期日是 2027-06-01（来源：warranty-invoice.pdf）。",
  "confidence": 0.86,
  "citations": [
    { "type": "fact", "id": 123, "snippet": "warranty_until=2027-06-01",
      "sourceId": 45, "sourceName": "warranty-invoice.pdf" }
  ],
  "retrievedAt": "2026-11-30T10:00:00Z"
}
```

**实现要点**
- 检索：`world_facts`（active）+ `world_events` + `world_sources` 原文，按 `user_id` 过滤；中文场景用关键词召回（ILIKE / pg_trgm）+ MaaS 重排，**不依赖中文分词插件**
- 如需持久化原文分片，新增 `source_chunks(source_id, chunk_index, content, user_id)`，上传抽取时写入
- Prompt 强制："只使用给定证据；每条结论标注 `[sourceId|factId]`；证据不足回答'资料中没有找到'"
- MaaS 不可用时降级为模板回答 + 证据列表，保证演示不白屏
- 引用点开原文：`type=fact` 跳事实详情；`type=source` 调 `GET /api/v1/sources/{sourceId}/download-url`（契约见 `api-specification.md` 4.5），云上返回 OBS 预签名直链（原 D10 收口项提前到 v2/cloud 消化）

**DoD**
- 10 个预设问题（保修、订阅、预算、截止日、证书、任务等）全部能答且引用可点开原文
- 跨账号问题返回空证据，不泄漏任何数据
- 无引用不输出结论

---

### P1-1 · 主动简报 + 决策推演升级（D4–D6）

从"发现问题"升级为"主动汇报 + 帮你算账"。

| 项 | 内容 |
| --- | --- |
| 用户价值 | 驾驶舱一进来就知道今天要处理什么；决策页能看到量化收益 |
| 云触点 | MaaS 写简报 + Redis 缓存 + 规则引擎同源数据 |
| 红线 | 简报结论必须能回指 `rule_code`，不能是模型自由发挥 |

**API 契约（新增/扩展）**

```
GET /api/v1/briefing?type=daily|weekly
resp: {
  "generatedAt": "...",
  "summary": "今天有 2 条高风险、1 个任务逾期。",
  "highlights": [
    { "ruleCode": "SUBSCRIPTION_EXPIRY_7D", "title": "...", "advice": "...",
      "evidence": [{ "factId": 123, "snippet": "..." }] }
  ]
}

POST /api/v1/decision/simulate   （扩展，保持旧 scenario 兼容）
body: { "entityId": 12, "scenario": "cancel_subscription" }
resp: {
  "before": { "monthlyCost": 68, "riskCount": 3 },
  "after":  { "monthlyCost": 0,  "riskCount": 1 },
  "monthlySaving": 68,
  "risksRemoved": 2,
  "timeline": [{ "date": "2026-12-01", "event": "..." }]
}
```

**实现要点**
- 简报数据来自规则命中 + 任务截止 + 即将到期事实；MaaS 只做自然语言组织，结论与 `rule_code` 由规则给
- Redis 缓存简报 30 分钟，手动"刷新"可强制重算
- 推演新增场景：`delay_goal`、`increase_budget`；输出必须是数字（省钱数、减少风险数、时间影响）

**DoD**
- 驾驶舱出现"今日简报"卡片，每条高亮带 `rule_code` 且可跳转到证据
- 决策页展示 before/after 对比图与量化收益
- MaaS 超时有降级模板，页面不白屏

---

### P1-2 · 规则资产化 + Agent 闭环（D7–D9）

| 项 | 内容 |
| --- | --- |
| 用户价值 | 规则可运营、Agent 操作可撤销，闭环可信 |
| 云触点 | RDS 配置表 + Redis 缓存规则 + OBS 审计留痕 |
| 红线 | 风险结论仍**只由规则产生**；模型只做解释；Agent 仅 L0–L2、不碰支付 |

**实现要点**
- 新增 `risk_rule_config(rule_code, enabled, threshold, params_json, description, advice_template)`；`RiskRuleEngine` 从配置读阈值与开关，Redis 缓存，不发布代码即可调
- 补齐规则：`SUBSCRIPTION_EXPIRY_7D`、`BUDGET_OVERSPENT`、`DUPLICATE_SUBSCRIPTION`、`SUBSCRIPTION_PRICE_CONFLICT`、`WARRANTY_EXPIRY_30D`、`DEADLINE_1D`（已有 `CERT_EXPIRY_30D`、`DATA_STALENESS_180D`）
- 每条规则四件套：触发条件 / 证据字段 / 解释模板 / 处置建议
- Agent：`authorize` 加幂等键；新增 `POST /api/v1/agent/runs/{id}/revoke`；`action_logs` 记录 before/after 与操作人；前端展示审计轨迹

**DoD**
- 改阈值只需改配置表，不动代码、不发版
- 重复点击授权不产生重复任务；撤销后任务/事实回到执行前状态
- 支付/外部高风险动作始终拒绝且有明确提示

---

## 2. 排期（12 天冲刺 + 4 天缓冲）

| 日期 | 阶段 | 主交付 | 负责 |
| --- | --- | --- | --- |
| 11/30–12/02 | D1–D3 | Ask NEXUS 问答 + 引用 + 隔离 | A 后端契约/检索，B Prompt/重排，C 问答页 |
| 12/03–12/05 | D4–D6 | 今日简报 + 决策推演升级 | A API/缓存，B 简报与推演算法，C 卡片/对比图 |
| 12/06–12/08 | D7–D9 | 规则外置 + Agent 幂等/撤销 | A 配置表/执行器，B 规则清单/解释，C 审计可视化 |
| 12/09–12/10 | D10–D11 | 收口：OBS 预签名 URL、Redis 缓存、空/错/加载态 | A/B/C |
| 12/11 | D12 | 3–5 分钟完整演示视频 + 架构图 + PPT 对齐 | C 主笔，A/B 校对 |
| 12/12–12/15 | 缓冲 | 演练、修 bug、上传（12/15 18:00 截止） | 全员 |

**并行原则**：先把本文件的 API 契约冻结，A/B/C 各自开 feature 分支；契约变更必须先在本文件更新并通知全员，再动代码。

---

## 3. 分工（三人可直接领取）

| 角色 | 负责 |
| --- | --- |
| **A · 后端与云架构**（用户） | 新增/扩展 API、数据库表与迁移、规则配置表、Agent 幂等与撤销、Redis 缓存、OBS 预签名 URL、云上部署与健康检查 |
| **B · AI 与智能引擎** | Ask NEXUS 检索重排与 Prompt、MaaS 简报生成、规则清单与解释模板、决策推演算法、降级策略 |
| **C · 前端与产品** | 新增 `/ask` 路由与对话 UI、驾驶舱简报卡片、决策页 before/after 可视化、Agent 审计轨迹、空/错/加载态、演示视频与 PPT 对齐 |

> 提交规范：`[A] feat: ...` / `[B] feat: ...` / `[C] feat: ...`，中文描述；所有 PR 目标分支 `develop`。

---

## 4. 不可破的红线

1. 风险结论**只由规则产生**，`rule_code` 可追溯；模型只做解释与语言组织。
2. Agent 仅 L0–L2 授权操作，**不碰支付交易**。
3. AK/SK、密码、API Key、JWT Secret 的值不入库、不截图、不进对话、不进日志。
4. 用户数据按 `user_id` 严格隔离，跨账号读写一律拒绝。
5. 演示与代码必须一致；代码跑不出来的效果不写进文档或视频。

---

## 5. 验收总表

| 能力 | 通过标准 |
| --- | --- |
| Ask NEXUS | 10 个预设问题全部有引用且可点开原文；跨账号返回空；无证据不编造 |
| 主动简报 | 驾驶舱可见；每条高亮带 `rule_code`；MaaS 超时不白屏 |
| 决策推演 | 输出省钱数、减少风险数、时间影响；与事实数据一致 |
| 规则资产化 | 改阈值不改代码；每条规则有四件套；测试全绿 |
| Agent 闭环 | 授权幂等、可撤销、审计可见；越权拒绝 |
| 演示就绪 | 3–5 分钟完整视频一镜到底；架构图与 PPT 对齐；新账号可复现全流程 |

---

## 6. 12-14 增补契约（md 导入链路审查修复：抽取人工确认 / 事件管理 / 告警透出）

> 依据 `docs/md导入链路审查汇报.md` 问题 #1/#2/#4/#5。先改本节再动代码（协作规约）。

### 6.1 抽取人工确认（问题 #1）

来源状态机扩展为：`pending → parsing → pending_review → parsed / failed`（`pending_review` 表示抽取完成、等待用户确认入库；抽取结果为空且无告警时直接 `parsed`）。

```
GET /api/v1/sources/{id}/extraction-preview    （仅 status=pending_review 可调）
resp: {
  "sourceId": "9", "fileName": "发票.pdf", "status": "pending_review",
  "factsCount": 2, "eventsCount": 1,
  "facts":   [{ "subjectType": "device", "subjectName": "ThinkPad X1",
                "predicate": "price", "objectValue": "8999.00", "confidence": 0.97 }],
  "events":  [{ "eventType": "asset", "title": "购买笔记本", "occurredAt": "2026-11-15T00:00:00Z", "confidence": 0.92 }],
  "warnings": ["E-LOW-CONF: 事件置信度过低已丢弃 event_2"]
}

POST /api/v1/sources/{id}/confirm-extraction
body: { "action": "confirm" | "discard" }
resp: { "status": "parsed", "factsCreated": 2, "eventsCreated": 1, "warnings": [...] }
```

- 语义：`confirm` → 按预览结果落库实体/事实/事件并置 `parsed`；`discard` → 丢弃抽取结果（原文分片保留，Ask 仍可引用原文）并置 `parsed`。
- 预览与确认共用同一次抽取结果（服务端内存缓存，按 sourceId 键控、容量上限淘汰；缓存失效时自动重抽）。
- 进入 `pending_review` 时写一条 system 通知（幂等：同一来源只通知一次），避免用户离开上传页后无人确认。

### 6.2 事件编辑/删除（问题 #2）

```
PUT    /api/v1/events/{id}    body: { "eventType"?, "title"?, "description"?, "occurredAt"?, "entityId"? }
DELETE /api/v1/events/{id}
```

- 全部字段可选，仅更新非空字段；`user_id` 严格隔离，跨账号按 90002 拒绝。
- `eventType` 校验沿用 6 值枚举；`entityId` 传入时校验实体归属。

### 6.3 抽取告警透出（问题 #5）+ 取消造名兜底（问题 #4）

- `ExtractionResult` 增加 `warnings` 字段：Parser 层（含 LLM JSON 根节点 `warnings` 数组合并）→ Provider → 编排服务 → 6.1 预览/确认响应透出前端。
- mock 抽取器识别不到主体名称时不再造"未命名设备/订阅/目标"：跳过该实体与关联事实，输出 `W-NAME-MISSING: 无法识别主体名称` 告警（前端可见）。
