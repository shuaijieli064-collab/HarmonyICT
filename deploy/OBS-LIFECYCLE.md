# OBS 桶生命周期策略方案（W-1）

> 适用桶：`NEXUS_OBS_BUCKET`（方案默认 `nexus-demo`，以 K-1 实际开通为准）。
> 对象键布局：`{userId}/{yyyyMM}/{uuid}.{ext}`（`ObsStorageProvider.store`），规则按**整桶**匹配，不做用户级前缀。
> 前置依赖：K-1 的 OBS 桶与 IAM AK/SK 就绪；本文件是方案，**桶开通后按第 3 节一次性下发**。
> 配套代码：预签名下载 `ObsStorageProvider.presignDownload`、接口契约 `api-specification.md` 4.5。

## 1. 为什么要做

- 代金券有限：用户上传的 PDF/图片长期堆在标准存储上是持续计费项，分层后存储单价下降。
- 碎片清理：上传走 `putObject` 单请求，正常不会产生碎片；但保留碎片清理规则是零成本的兜底。
- 合规：比赛后演示数据有明确留存期，避免用户资料在桶里"永久留存"。

## 2. 策略设计（`obs-lifecycle.json`）

| 规则 ID | 匹配 | 动作 | 目的 |
| --- | --- | --- | --- |
| `nexus-tier-warm-30d` | 整桶 | 30 天后转 **低频访问（WARM）** | 原文超过一个月基本不再被查看；WARM 仍毫秒级可读，预签名直链照常工作 |
| `nexus-abort-multipart-3d` | 整桶 | 3 天后清理未完成的分片上传 | 兜底，防止异常中断的 multipart 持续占用存储 |

**刻意不做的两件事（与预签名下载直接相关）：**

1. **不转归档（COLD）/深度归档。** 归档对象 GET 前必须先 `RestoreObject` 解冻（分钟到小时级），`GET /download-url` 返回的预签名直链会直接失败——"引用点开原文"（Ask NEXUS DoD）会断。除非产品上接受"老资料需等解冻"，否则不加 COLD 转换。
2. **默认不配过期删除。** 见第 5 节待拍板项；自动删除用户资料是产品决策，不应由部署线默认开启。

**阈值约束（避免补收提前删除费）：** WARM 最小存储时长 30 天，所以 `Days=30` 是不触发补收费的下限，不要再调小。

## 3. 落地方式（二选一，桶开通后执行一次）

### 方式 A：控制台（零命令行，推荐演示期用）

1. 控制台 → 对象存储服务 OBS → 进入目标桶 → 「基础配置」→「生命周期规则」。
2. 新建规则 1：名称 `nexus-tier-warm-30d`，前缀留空（整桶），状态启用，勾选「转换存储类别」→ 30 天 → 低频访问存储。
3. 新建规则 2：名称 `nexus-abort-multipart-3d`，前缀留空，勾选「清理未完成的分段上传」→ 3 天。
4. 保存后在规则列表截图，归档到 `docs/evidence/cloud/obs-lifecycle.png`。

### 方式 B：obsutil（配置入库，可复现）

```bash
# 下发前先备份现有规则：PUT 是整体覆盖，不合并！
obsutil lifecycle obs://<bucket> -method=get -localfile=./lifecycle.backup.json

# 下发（若 backup 里有别人的规则，先手工合并进 obs-lifecycle.json 再执行）
obsutil lifecycle obs://<bucket> -method=put -localfile=./deploy/obs-lifecycle.json

# 验证
obsutil lifecycle obs://<bucket> -method=get
```

> JSON 字段为 obsutil 生命周期配置文件格式（`Rules[].ID/Prefix/Status/Transitions[].Days,StorageClass/Expiration.Days/AbortIncompleteMultipartUpload.DaysAfterInitiation`），`StorageClass` 取值 `WARM | COLD | DEEP_ARCHIVE`。

## 4. 与预签名下载的衔接（前端 / A 排障用）

| 对象状态 | 预签名 GET 行为 | 处理 |
| --- | --- | --- |
| 标准存储 | 200，浏览器内联展示 | 正常路径 |
| 低频访问（WARM） | 200，毫秒级，OBS 侧按取回计费 | 正常路径；预签名 URL 不需要任何改动 |
| 归档（COLD） | **失败（需先解冻）** | 当前策略不会产生；若未来启用，`download-url` 需先调 `RestoreObject` 并提示等待 |
| 已过期删除 | 404 | 前端对 `download-url` 打开的 404 统一提示「原文已过期或被清理」，不要白屏 |

预签名 URL 有效期（默认 10 分钟，钳制 1 分钟~1 小时）**独立于**生命周期规则；规则变更不影响已签发链接的过期时间。

## 5. 待拍板项

| # | 事项 | 建议 | 需谁拍板 |
| --- | --- | --- | --- |
| 1 | 是否加过期删除规则 `nexus-expire-365d`（`{"Expiration":{"Days":365}}`） | 比赛后再加；演示期不加，避免演示中途"原文打不开" | A |
| 2 | 是否启用 COLD 节省更多 | 不启用；与"点开原文"冲突 | A |

## 6. 回滚

控制台直接「停用/删除」对应规则；或 obsutil 重新 `-method=put` 第 3 节备份的 `lifecycle.backup.json`。已转换到 WARM 的对象**不会自动转回**标准存储（需手工复制覆盖），仅影响后续对象。

## 7. 变更记录

| 日期 | 说明 |
| --- | --- |
| 2026-11-29 | 首版（W-1）：两规则方案 + 两种落地方式 + 预签名衔接说明；过期删除留待拍板 |
