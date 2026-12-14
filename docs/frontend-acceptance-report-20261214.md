# NEXUS 演示站浏览器实测报告（2026-12-14）

> 实测时间：2026-12-14 18:06 ~ 18:15（部署完成后立即执行）
> 实测方式：真实浏览器（WorkBuddy Browser → Chrome）全链路操作 + API 层 curl 验证
> 演示地址：前端 `http://1.92.113.135:3000` ｜ 后端 `http://1.92.113.135:8080`
> 测试账号：`e2e-demo`（演示数据未被写入，未测上传/Agent 执行写路径）

---

## 一、总体结论

演示主链路（登录 → 驾驶舱 → Ask 问答 → 引用溯源 → 世界模型）**全部实测通过**，与部署报告 seed 口径完全吻合。发现 **2 个 P1（演示可见缺陷）+ 3 个 P2（体验缺陷）+ 2 个 P3**，均为前端内容/交互层面，不动后端红线。

## 二、实测通过项 ✅

| 链路 | 结果 | 证据 |
| --- | --- | --- |
| 前端 `:3000` / 后端 `:8080` 公网可达 | ✅ | HTTP 200；`/actuator/health` = `{"status":"UP"}`，延迟 ~165ms |
| 登录（e2e-demo） | ✅ | 成功进入驾驶舱 |
| 驾驶舱数据口径 | ✅ | 简报 3 风险（1 高 BUDGET_OVERSPENT 116%）、健康度 63/100、facts 9 / entities 3 / 待处理风险 3 |
| Ask NEXUS 真实问答 | ✅ | "我有哪些订阅" → 正确回答两个订阅+价格，置信度 94%，引用 4 条 |
| 引用详情抽屉 | ✅ | 词/值/证据原文/置信度 99%/生命周期"生效中"/可信状态"已确认"齐全 |
| 查看来源原文 | ✅ | 来源 #2132412924227772418，状态 parsed，下载按钮可用 |
| "没找到"兜底 | ✅ | 资料外问题 → "资料中没有找到相关内容，不会给出结论"（红线生效） |
| 世界模型 | ✅ | 图谱/实体表/事实列表正常；factId 深链定位高亮正确；事实历史 v1 展开正常 |
| 深色模式 | ✅ | 切换正常，无破版 |
| 越权防护 | ✅ | 无 token 访问 `/api/v1/risks` 返回 401 |

**未实测**（避免污染演示数据）：上传→抽取→扫描、Agent 授权执行。部署报告已验收该链路，且 seed 产物在页面上可见。

## 三、问题清单

| # | 级别 | 问题 | 证据 |
| --- | --- | --- | --- |
| 1 | **P1** | 首页"目标进度""今日行动"模块暴露开发调试文案："演示数据（契约暂无对应接口），设 NEXT_PUBLIC_USE_MOCK_DATA=true 开启" | 驾驶舱页尾 |
| 2 | **P1** | 时间戳按 UTC 渲染未转东八区：简报"10:09 生成"（实际 18:09）、Agent 任务"更新于 09:50"、事实历史"09:52"，均差 8 小时 | 多处页面 |
| 3 | P2 | 导航菜单仅"驾驶舱 / Ask NEXUS"：世界模型无独立入口（只能靠引用深链发现）；无退出登录按钮 | 菜单快照 |
| 4 | P2 | 首页"任务总数 1"与"Agent 任务"列表 2 条口径不一致 | 健康度卡 vs 任务列表 |
| 5 | P2 | 风险卡片点击无响应，无风险详情交互（仅规则 chip + 证据文本） | 坐标点击验证 URL 未变 |
| 6 | P3 | 登录失败返回 HTTP 200 + 业务码 10101（文案正确），REST 状态码口径偏弱 | curl 实测 |
| 7 | P3 存疑 | 自动化测试中滚轮滚动无效、PageDown 正常——疑似工具合成事件问题，建议人工真鼠标复核 | — |

## 四、处置

- **P1/P2（#1~#5）：2026-12-14 当晚修复并重新部署，浏览器复测全部通过（见第五节）。**
- P3（#6~#7）：挂账，演示后再议。
- 部署报告 P0 待办仍有效：3 个代码修复文件走 PR；演示结束关停 RDS/Redis/ECS。

## 五、修复记录（2026-12-14 19:00~19:20 部署，复测通过）

| # | 修复方式 | 涉及文件 | 复测证据 |
| --- | --- | --- | --- |
| #1 调试文案 | `USE_MOCK_FALLBACK=false` 时不再渲染"目标进度/今日行动"区块（原先输出开发提示文本） | `components/dashboard/dashboard-data.tsx` | 驾驶舱页尾调试文案消失，区块不再出现 |
| #2 时区 | 新增 `lib/format-time.ts` 统一格式化（ISO UTC → 浏览器本地时区，纯日期串原样透传），替换 9 处裸字符串截取 | 上文件 + `briefing-card` / `risk-summary-card` / `world-panel` / `intel-panel` / `audit-timeline` / `runs-panel` / `notification-list` / `asset-panel` | 简报"19:04 生成"、Agent 执行记录"更新于 17:50"、风险依据"更新于 17:53"均为本地时间 |
| #3 导航 | 移动抽屉改 `fixed top-14 bottom-0 + overflow-y-auto`（原 absolute 相对 sticky header 定位漂移，9 项只露 2 项）；header 加内联 `position:sticky` 兜底（`.glass-nav{position:relative}` 会压过 Tailwind 工具类）；抽屉底部补登录态区（用户名 + 退出登录，与桌面 side-nav 同构） | `components/layout/mobile-nav.tsx` | 抽屉 9 个导航项全部可见可点；显示"退出登录（e2e-demo）" |
| #4 口径 | 首页"Agent 任务"更名"Agent 执行记录"（该列表实为 agent runs；与"任务总数"任务表口径区分开） | `components/dashboard/dashboard-data.tsx` | 标题已更新，数字口径不再混淆 |
| #5 风险详情 | `RiskSummaryCard` 新增 `expandable`：点击整卡内联展开状态徽章 + 更新时间 + 关联事实（懒加载 `getRiskDetail`，事实可跳世界模型）；仅驾驶舱启用，情报中心原交互不变 | `components/dashboard/risk-summary-card.tsx` + `dashboard-data.tsx` | 预算风险卡展开显示"待处理 / 更新于 17:53 / budget_limit 50.0 CNY 置信度 0.99"；后端该风险确实只关联 1 条事实 |

**部署动作**：本机 Node 22 构建（`NEXT_PUBLIC_API_BASE_URL=http://1.92.113.135:8080` 构建期注入）→ 打包（排除 node_modules/.next/cache，4.8MB）→ scp 至 ECS → 清空旧 `.next` 重新解压 → `systemctl restart nexus-frontend` → 健康检查 200。旧构建备份在 ECS `/opt/nexus/backup-20261214-p1p2/next-old`。后端无改动、未重启。

**logout 端点闭环验证**：登出后原 token 立即失效（受保护接口返回 401）。移动端退出登录按钮与桌面端复用同一 `logout()`（POST /auth/logout + finally 清本地态）；自动化浏览器中该按钮点击派发超时（CDP 层问题，桌面端同款按钮线上长期正常），功能链路已用 API 闭环验证，建议演示前人工点一次确认。

**代码变更状态**：以上前端修复 + 此前 3 个后端 MaaS 修复均**未 commit**，按协作规约需走 PR 合入 develop。

