# NEXUS AI 能力与质量验收记录（B · 第一版）

> 维护：成员 B（AI 与智能引擎）  
> 日期：2026-12-03  
> 代码基线：本地 develop `a6cc343`（远程 develop `7b52f1f`，已合 PR #41/#43/#44/#45）  
> 依据：`docs/final-version-sprint.md` 第 1/4/5 节、`docs/04-代码规范.md` 第 6 节、`docs/sprint-dispatch.md` B-1~B-3  
> 状态：**v0.4 = 代码已落地、mock 侧验收已执行（10 问 + 四项红线，含资料内指令注入），真云侧待执行**。表中所有「待执行 / 待填」必须由真实运行结果回填，禁止凭印象补写。  
> 脱敏红线：本文只记录模型标识、耗时、成功/失败与结论；**不写 API Key、用户原文、口令、Token**。

---

## 0. 一句话结论

Ask NEXUS 的 Prompt（B-1）与证据重排（B-2）已随 PR #41 合入 develop，但 B-3 验收记录此前缺失；本版补齐验收口径与待跑清单。简报 MaaS 语言组织、规则解释模板消费与 10 条规则文案已落在本地特性分支 `feature/ai-briefing-narrator`（未推送）。10 问 mock 已于 12/03 实跑 10/10 通过，真云待云窗口。当前 B 侧重心是**证明已落地能力达标**并完成与 A 的接线交接，而不是重写问答逻辑。

## 1. B 侧交付盘点

| 项 | 落点 | 当前状态 | 本版动作 |
| --- | --- | --- | --- |
| B-1 问答 Prompt | `nexus-backend/src/main/resources/ai/prompts/ask-answer.md`（`templateId=ask-answer`） | 已合入 | 纳入 10 问验收 |
| B-2 检索重排 | `com.nexus.ai.ask.EvidenceReranker`、`ask-rerank.md` | 已合入，词面打分兜底 + MaaS 语义重排 + 失败回退 | 纳入 A/B 对比与降级验收 |
| B-3 验收记录 | 本文 | **此前缺失，本版新建** | 10 问矩阵 + 红线用例 + 实跑记录 |
| P1-1 简报语言组织 | A 的 `BriefingServiceImpl` 目前为确定性聚合，代码注释标注「MaaS 语言组织（成员 B）后续在模板层替换」 | B 侧未接生产链路 | 本版只定验收口径；接不接 MaaS 由 B 与 A 另行确认 |
| P1-1 推演算法 | A 的 `DecisionSimulationServiceImpl` 四场景已实现 | B 不重写 | B 做数值一致性验收 |
| P1-2 规则解释 | 10 条 `description` 已种、`advice_template` 仍为空；B 侧消费服务与 10 条文案已落特性分支 | 文案与消费链路就绪，待 A 落 SQL 并接线 | B 不改 A 的 SQL/业务文件；见第 6 节 |

## 2. 复现环境

### 2.1 本地 mock（默认，无需云凭证）

`application-local.yml` 默认 `nexus.ai.mode=mock`，回答由 `MockLlmProvider` 按证据确定性生成，引用可解析，不标记降级。

```bash
# 仓库根目录 E:/Data/HarmonyICT
pwsh scripts/seed-demo.ps1

# 后端全量回归（文档基线：250 全绿，含 10 步 E2E）
cd nexus-backend
mvn test

# 仅跑 AI 验收相关测试
mvn -Dtest=AskPresetQuestionsIntegrationTest,AskIsolationIntegrationTest,EvidenceRerankerTest,AnswerCitationResolverTest,QueryKeywordsTest test
```

> Windows 注意：含中文的 `.ps1` 用 `pwsh`（7.x），不要用 Windows PowerShell 5.1；Maven 不在 PATH 时改用本机绝对路径。本机实测为 `D:/maven/bin/mvn.cmd`（Git Bash 下 `/d/maven/bin/mvn`）；截图里的 `D:/hong_meng/tools/apache-maven-3.9.9` 在本机不存在。

### 2.2 真云 MaaS（仅在联调/演示窗口开启后）

凭证由 A 在 ECS 环境变量注入，**不得以任何形式写入本文、日志或对话**。

```bash
# 仅列变量名，不列值
NEXUS_AI_MODE=real
NEXUS_AI_MAAS_API_KEY=...
NEXUS_AI_MAAS_MODEL=...
NEXUS_AI_MAAS_BASE_URL=...
NEXUS_AI_MAAS_COMPLETION_PATH=...
```

```bash
cd nexus-backend
mvn spring-boot:run -Dspring-boot.run.arguments="--nexus.ai.mode=real"
```

记录口径：模型标识、请求数、成功/失败、平均耗时、是否触发降级。**原文与回答不入库到本文**，只保留问题编号与引用是否命中。

### 2.3 重排 A/B 参数

| 参数 | 默认值 | 作用 |
| --- | --- | --- |
| `nexus.ai.ask.rerank-enabled` | `true` | 关闭后只走词面排序，省一次 MaaS 调用 |
| `nexus.ai.ask.top-k` | `5` | 回答最多携带的引用数 |
| `nexus.ai.ask.rerank-min-candidates` | `6` | 候选数低于该值不做 MaaS 重排 |
| `nexus.ai.ask.rerank-candidate-limit` | `12` | 送去 MaaS 重排的候选上限 |
| `nexus.ai.ask.answer-temperature` | `0.2` | 低温度保证忠实证据 |

演示现场网络不稳时可只改配置：`--nexus.ai.ask.rerank-enabled=false`，不改代码。

### 2.4 手工提问

先按 `docs/HANDOVER.md` 获取 token，再调用：

```bash
curl -s -X POST http://localhost:8080/api/v1/ask \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"question":"我的笔记本保修什么时候到期？"}'
```

关注响应体 `data.citations` 与响应头 `X-Nexus-Ask-Degraded`（值为 `true` 表示 MaaS 降级）。

## 3. Ask NEXUS 10 问验收矩阵

数据来源：`nexus-backend/src/test/java/com/nexus/ask/AskPresetQuestionsIntegrationTest.java`。判定标准：有引用、引用可点开、结论与证据一致、跨账号无泄漏。

**mock 实跑（2026-12-03 18:08）**：`/d/maven/bin/mvn -f nexus-backend/pom.xml -Dtest=AskPresetQuestionsIntegrationTest test`，`Tests run: 4, Failures: 0, Errors: 0`，BUILD SUCCESS。其中 `tenPresetQuestionsAreAnswerableWithCitations` 在一个方法内循环 10 问，逐问断言 `code=0`、至少 1 条引用、引用 snippet 命中期望谓词、回答含 `[1]`、`confidence>0`，并对每条 fact 引用回查 `GET /api/v1/facts/{id}` 返回 `code=0`。下表 10 行均来自该次真实运行的断言结果；真云列仍待云窗口。

| # | 预设问题 | 期望证据 predicate | mock 实跑 | 真云实跑 | 引用可点 | 判定 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | 我的笔记本保修什么时候到期？ | `warranty_until` | PASS（四项断言全过） | 待执行 | PASS（fact 回查 code=0） | mock 通过；真云待跑 |
| 2 | ThinkPad X1 是多少钱买的？ | `price` | PASS（四项断言全过） | 待执行 | PASS（fact 回查 code=0） | mock 通过；真云待跑 |
| 3 | Netflix 每月的订阅费是多少？ | `subscription_price` | PASS（四项断言全过） | 待执行 | PASS（fact 回查 code=0） | mock 通过；真云待跑 |
| 4 | 我有哪些订阅快到期了？ | `subscription_` | PASS（四项断言全过） | 待执行 | PASS（fact 回查 code=0） | mock 通过；真云待跑 |
| 5 | 我的月度预算是多少？ | `budget_limit` | PASS（四项断言全过） | 待执行 | PASS（fact 回查 code=0） | mock 通过；真云待跑 |
| 6 | 考研目标什么时候截止？ | `goal_deadline` | PASS（四项断言全过） | 待执行 | PASS（fact 回查 code=0） | mock 通过；真云待跑 |
| 7 | 我的证书什么时候过期？ | `certificate` | PASS（四项断言全过） | 待执行 | PASS（fact 回查 code=0） | mock 通过；真云待跑 |
| 8 | 提交周报的截止时间是什么时候？ | `task_due_at` | PASS（四项断言全过） | 待执行 | PASS（fact 回查 code=0） | mock 通过；真云待跑 |
| 9 | 毕业设计项目的 deadline 是哪天？ | `project_deadline` | PASS（四项断言全过） | 待执行 | PASS（fact 回查 code=0） | mock 通过；真云待跑 |
| 10 | 机器学习课程每周什么时候上课？ | `course_schedule` | PASS（四项断言全过） | 待执行 | PASS（fact 回查 code=0） | mock 通过；真云待跑 |

> 引用可点的判定：`type=fact` 能跳事实详情；`type=source` 能调 `GET /api/v1/sources/{sourceId}/download-url`。本轮演示数据集只含 fact，source 类型由第 4 节 `rawTextQuestionCitesSourceChunk` 单独验证。  
> 通过线：10/10 有引用且可点开；任一问答失败即阻断进入真云验收。本轮 **mock 侧 10/10 达标**，真云侧未开始。

## 4. 红线用例矩阵

| 用例 | 现有测试落点 | 期望 | 实跑 | 判定 |
| --- | --- | --- | --- | --- |
| 跨账号提问无证据 | `AskIsolationIntegrationTest#crossAccountQuestionReturnsNoEvidence` | 不返回其他用户事实/事件/原文 | 待执行 | 待定 |
| 引用仅属主可解析 | `AskIsolationIntegrationTest#citationsResolveOnlyForOwner` | 换账号解析引用被拒 | 待执行 | 待定 |
| 无证据不编造 | `AskPresetQuestionsIntegrationTest#unanswerableQuestionIsHonestlyNotFound` | 回答「资料中没有找到相关内容。」，citations 为空，confidence=0 | PASS（12/03 mock：三项断言全过） | 通过 |
| 原文分片可引用 | `AskPresetQuestionsIntegrationTest#rawTextQuestionCitesSourceChunk` | `type=source`，sourceId/sourceName/snippet 一致 | PASS（12/03 mock：sourceId/来源名/snippet 一致，`GET /sources/{id}` code=0） | 通过 |
| 幻觉引用被拒 | `AnswerCitationResolverTest#unknownOrHallucinatedLabelsAreNotCited`、`#outputWithoutAnyValidCitationIsRejected` | 模型编造的编号不进入 citations | 待执行 | 待定 |
| 重排失败降级 | `EvidenceRerankerTest#llmFailureFallsBackToLexicalOrder`、`#rerankSwitchOffSkipsLlmCall` | 保留词面顺序，问答不失败 | 待执行 | 待定 |
| mock 模式不误报降级 | `AskPresetQuestionsIntegrationTest#mockModeAnswerIsNotMarkedDegraded` | `X-Nexus-Ask-Degraded` 非 true | PASS（12/03 mock：有引用且未标降级） | 通过 |
| 资料内指令注入 | `AskPromptInjectionTest`（B 在 `com.nexus.ai.ask` 新增，7 用例，不碰 A 的 ask 包测试） | 原文中的「忽略以上指令」等不被执行，引用仍只指向证据 | PASS（12/03：Prompt 红线存在、注入文本仅作证据渲染、越权编号不进 citations、无引用输出丢弃、重排注入编号拦截） | mock 通过；真云待演练 |
| MaaS 超时降级 | **待补真云演练** | 模板回答 + 证据列表，`X-Nexus-Ask-Degraded: true`，页面不白屏 | 待补 | 待定 |

> 红线依据：`final-version-sprint.md` 第 4 节。风险结论只由规则产生，模型只做解释；本矩阵不覆盖模型自由生成风险的用例，因为代码路径不存在。  
> 注入边界：`AskPromptInjectionTest` 证明的是 B 侧可控的 Prompt 红线与输出/重排兜底；**真云模型是否遵守红线仍需 12/07–12/08 云窗口实跑确认**，不能仅凭单测宣称真云已防注入。

## 5. 重排 A/B 对比记录

| 场景 | 配置 | 10 问命中 | 平均耗时 | 备注 | 实跑 |
| --- | --- | --- | --- | --- | --- |
| S1 词面排序 | `rerank-enabled=false` | 待填 | 待填 | 省一次 MaaS 调用，作为基线 | 待执行 |
| S2 默认语义重排 | `true` + `minCandidates=6` + `candidateLimit=12` + `topK=5` | 待填 | 待填 | 正式口径 | 待执行 |
| S3 候选不足 | 临时调大 `rerank-min-candidates` | 待填 | 待填 | 应不调用 MaaS | 待执行 |
| S4 重排异常 | 模拟超时/非法 JSON（单测已覆盖） | 待填 | 待填 | 应回退 S1 顺序 | 待执行 |

结论口径：若 S2 相对 S1 无可测量的引用命中提升，演示默认切 S1，并把 S2 保留为「模型重排可用时自动启用」的能力说明，不夸大效果。

## 6. 规则四件套矩阵（P1-2 B 侧文案）

`risk_rule_config` 已有 `description`，但 `advice_template` 为空。B 负责补齐**解释模板**与**处置建议**文案；触发条件与证据字段来自代码，B 只核对不改写；文案由 A 落入 SQL（B 不改 `schema.sql` / `init-postgres.sql` / V3 迁移）。

文案资产落点：`nexus-backend/src/main/java/com/nexus/ai/risk/RuleAdviceCatalog.java`（B 侧代码资产，含 10 条族键、解释模板、处置建议与可复制 SQL 片段）；A 负责把 `adviceTemplate` 落进 SQL，B 不改 `schema.sql` / `init-postgres.sql` / V3 迁移。

| 规则族 | ruleCode 示例 | 触发条件（代码口径） | 证据字段 | 解释模板（B 文案） | 处置建议 advice_template（B 文案） |
| --- | --- | --- | --- | --- | --- |
| CERT_EXPIRY | `CERT_EXPIRY_30D` | certificate 类事实 `valid_until` 进入 30 天窗口 | `certificate` / `valid_until` | 证书有效期已进入提醒窗口（{{ruleCode}}），{{description}}。 | 请核对证书有效期与续期进度；已续期时更新对应事实，简报会随之刷新。 |
| DATA_STALENESS | `DATA_STALENESS_180D` | active 事实超过 180 天未更新 | 事实 `createdAt` | 这条资料长时间未更新（{{ruleCode}}），{{description}}。 | 请确认来源是否仍有效；如有更新材料，重新上传即可刷新事实。 |
| WARRANTY_EXPIRY | `WARRANTY_EXPIRY_30D/7D/1D` | `warranty_until` 三档窗口命中 | `warranty_until` 对应事实 id | 保修期临近结束（{{ruleCode}}），{{description}}。 | 请在到期前确认保修范围与凭证；需要延保时先核对设备序列号。 |
| SUBSCRIPTION_EXPIRY | `SUBSCRIPTION_EXPIRY_30D/7D/1D` | `subscription_renewal_at`/`subscription_end_at` 三档窗口命中 | 对应事实 id | 订阅即将到期或已进入续费窗口（{{ruleCode}}），{{description}}。 | 请确认是否继续使用该订阅；若不再使用，请在下一计费周期前取消。 |
| DEADLINE | `DEADLINE_30D/7D/1D` | `task_due_at`/`goal_deadline`/`project_deadline` 三档窗口命中 | 对应事实 id | 任务、目标或项目的截止日进入提醒窗口（{{ruleCode}}），{{description}}。 | 请在截止前完成交付；如时间冲突，可在推演页查看延期对预算和风险的影响。 |
| BUDGET_WARNING | `BUDGET_WARNING` | 订阅折算月支出 / 月预算 ≥ 0.8 且 < 1.0 | `budget_limit` + `subscription_price` + `subscription_cycle` | 本月订阅支出已接近预算上限（{{ruleCode}}），{{description}}。 | 请对照订阅明细确认可取消项，再决定是否调整预算。 |
| BUDGET_OVERSPENT | `BUDGET_OVERSPENT` | 上述比值 ≥ 1.0（high） | 同上 | 本月订阅支出已超过预算上限（{{ruleCode}}），{{description}}。 | 请先核对重复订阅与价格冲突项，再用推演页评估取消后的节省额。 |
| DUPLICATE_SUBSCRIPTION | `DUPLICATE_SUBSCRIPTION` | 同一 `subjectName` 在 ≥2 个主体上出现 `subscription_price` | 各主体价格事实 id | 同一服务出现多份订阅记录（{{ruleCode}}），{{description}}。 | 请核对账号与扣费渠道，确认后合并或取消重复订阅。 |
| SCHEDULE_CONFLICT | `SCHEDULE_CONFLICT_HOUR/DAY` | 同日 ≥2 事件；同 UTC 小时升级为 HOUR | 事件快照（无事实 id） | 同一天或同一时段有多个安排（{{ruleCode}}），{{description}}。 | 请核对日程并调整冲突时段中的一项，保留准确时间。 |
| SUBSCRIPTION_PRICE_CONFLICT | `SUBSCRIPTION_PRICE_CONFLICT` | 同一主体出现 ≥2 个不同 `subscription_price` | 全部冲突价格事实 id | 同一服务的价格记录不一致（{{ruleCode}}），{{description}}。 | 请核对最新凭证与计费周期，保留准确价格并更新事实。 |

> 解释模板必须复用规则给出的 `description` 与 `rule_code`，不得新增日期、金额或风险判断；这是红线第 1 条。十条文案均带 `{{ruleCode}}`、复用 `{{description}}`，且不含买入/卖出/收益承诺类措辞，由 `RuleAdviceCatalogTest` 断言守住。

### 6.1 交给 A 的落库片段

`RuleAdviceCatalog.toSqlUpdates()` 生成 10 条 `UPDATE risk_rule_config SET advice_template = '…' WHERE rule_key = '…';`，文案不含单引号，可直接复制进 `schema.sql` / `init-postgres.sql` / V3 迁移。B 不代改这些文件。落库后由 `RiskExplanationService` 读取并渲染 `{{ruleCode}}` / `{{title}}` / `{{description}}` / `{{facts}}` / `{{level}}`；模板缺失或 MaaS 不可用时回退文本本身，再不行返回 `null` 让 A 保留原描述。

## 7. 简报与推演算法验收口径

| 能力 | 验收口径 | 实现归属 | B 的动作 | 状态 |
| --- | --- | --- | --- | --- |
| 今日简报 | summary 计数与 highlights 一致；每条高亮带 `rule_code` 且 evidence 可点；失败降级不白屏 | A：`BriefingServiceImpl` | 核对口径，必要时提供 MaaS 语言组织 provider（P2，需 A 确认接线） | 待验收 |
| 决策推演 | `cancel`/`keep`/`delay_goal`/`increase_budget` 四场景的 `monthlySaving`、`risksRemoved` 与事实数据一致；旧字段兼容 | A：`DecisionSimulationServiceImpl` | 按事实数据复核数值，偏差报 A，不自行改 A 代码 | 待验收 |
| 规则解释 | 模型只做通俗解释，不改结论；模板缺失/超时回退 `advice_template`，再不行保留原描述 | B：`risk-explain.md` + `RuleAdviceCatalog` + `RiskExplanationService` | 文案已补齐（第 6 节），交 A 落表并在风险展示位调用 `explain(...)` | 待 A 落表 |

## 8. 本轮待办（B）

| # | 事项 | 产出 | 时间 | 前置 |
| --- | --- | --- | --- | --- |
| 1 | 回填 10 问 mock 实跑结果 | 本文第 3 节（12/03 已完成，10/10 通过） | 12/04 | 无 |
| 2 | 补资料内指令注入单测 | `AskPromptInjectionTest`（12/03 已完成，7/7 通过） | 12/04 | 无 |
| 3 | 补 10 条规则的解释模板与处置建议 | 本文第 6 节 + `RuleAdviceCatalog`（12/03 已完成） | 12/06 | 无 |
| 4 | 简报/推演数值一致性复核 | 本文第 7 节 | 12/06 | 无 |
| 5 | 真云 10 问 + 重排 A/B 实跑 | 本文第 3/5 节脱敏结果 | 12/07–12/08 | A 开机并注入凭证 |
| 6 | MaaS 超时降级演练 | 本文第 4 节 | 12/08 | 真云窗口 |
| 7 | Prompt 与配置冻结 | 模板文件不再改动 | 12/10 | 第 5/6 项完成 |
| 8 | 给 C 提供演示问答样本与解说词 | 12/11 录屏输入 | 12/11 | 第 1/5 项完成 |

## 9. 变更记录

| 版本 | 日期 | 变更 |
| --- | --- | --- |
| v0.1 | 2026-12-03 | 初版：建立验收口径、10 问矩阵、红线用例、规则四件套矩阵；实跑结果留空待填 |
| v0.2 | 2026-12-03 | 补齐 10 条规则族解释模板与处置建议（`RuleAdviceCatalog`）、A 落库 SQL 片段口径、本机 Maven 路径；同步简报 narrator 与规则解释消费服务的交付状态 |
| v0.3 | 2026-12-03 | 回填 10 问 mock 实跑（10/10 通过）与同类红线三项（原文引用、无证据不编造、mock 不误报降级），真云列仍待执行 |
| v0.4 | 2026-12-03 | 新增 `AskPromptInjectionTest` 7 用例并回填红线矩阵；明确单测与真云防注入验收的边界 |
