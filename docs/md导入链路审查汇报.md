# 「上传 md → 自动抽取 → 保存」链路问题汇报

> 审查范围：前端（nexus-frontend）+ 后端（nexus-backend）全链路代码（只读审查，未改任何文件）。
> 涉及文件：`ExtractionPipelineService`、`RuleBasedExtractor`、`ExtractionOutputParser`、`SourceController`、`WorldEventController`、`WorldFactServiceImpl`、`upload-panel.tsx`、`dashboard-data.tsx` 等。

## 结论

抽取链路目前是「**上传即自动判定入库、错误不可见、错误不可改**」：结果直接落库，无人工确认；事件既无前端展示入口，也无后端编辑/删除接口；识别失败会静默造名、造时间。

## 问题清单（按严重度）

| # | 问题 | 严重度 | 证据 | 建议 |
|---|------|--------|------|------|
| 1 | 抽取后直接落库，**无人工确认环节** | 🔴 高 | 上传后 `@Async` 异步全自动走完 pending→parsed，无待确认状态 | 加 `pending_review` 状态 + 确认接口，前端弹确认卡片 |
| 2 | 事件**无法编辑/删除**，且前端只读展示 | 🔴 高 | `WorldEventController` 只有 POST/GET/GET{id}，无 PUT/DELETE；前端无事件 CRUD 入口（`createEvent` 未被引用） | 补事件 PUT/DELETE + 前端事件管理 |
| 3 | 事件无时间时**写当前时间**，产生假数据 | 🔴 高 | `WorldEventServiceImpl.create()` 对 null 写 `Instant.now()`；与 `events-ingestion-plan.md` 拍板「缺失即跳过、不写 now」矛盾 | 抽取链路缺失时间即跳过该事件 |
| 4 | 识别不到名称时**造"未命名目标/设备/订阅"** | 🟠 中 | `RuleBasedExtractor.detectEntityName()` 兜底造名 | 改为提示「无法识别，请确认」，不自动造名 |
| 5 | 置信度 < 0.5 的事件**静默丢弃** | 🟠 中 | `ExtractionOutputParser.MIN_EVENT_CONFIDENCE`，丢弃不提示 | 丢弃时计数并透出给前端 |
| 6 | md 中的 **tasks（任务）解析后不落库** | 🟡 低 | `DefaultExtractionProvider` 注释「tasks 暂不落库」 | 落库或至少前端提示 |
| 7 | 来源**无删除/重传入口**，通知文案却引导"删除后重新上传" | 🟡 低 | `SourceController` 无 DELETE；前端无来源管理页 | 补删除/重传，或改通知文案 |
| 8 | 事件类型被压成 `other`，语义丢失 | 🟡 低 | `EVENT_TYPE_MAP`（如 deadline→other），库表枚举仅 6 值 | 补类型或放宽枚举 |

## 背景补充

- 以上「未命名」「tasks 不落库」等行为均出现在 **mock 模式**（`application-local.yml` 配 `nexus.ai.mode: mock`）；切 real（华为云 MaaS）后识别由大模型完成，需另行验收。
- PNG 上传失败属同一 mock 原因：`MockOcrProvider` 对图片不识别返回空文本 →「抽取原文不能为空」，与文件内容无关。

## 优先级建议

1. **立即修**：#1 无确认、#2 事件不可改、#3 假时间（影响数据可信度与演示体验）。
2. **演示前修**：#4 造名、#5 静默丢弃（影响演示观感）。
3. **后续排期**：#6-#8。