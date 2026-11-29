package com.nexus.world.dto;

import java.time.Instant;

/**
 * 来源原文下载直链响应，字段与 api-specification.md 4.5 契约一致。
 *
 * @param sourceId  来源 ID（雪花数字，序列化为字符串）
 * @param provider  存储实现：huawei-obs 为预签名直链；local 为需认证的后端相对路径
 * @param url       直链或相对路径。OBS 形态内含 AK 标识与派生签名：禁止写日志、禁止落库（红线 3）
 * @param expiresAt 直链失效时间；local 形态为 null
 */
public record SourceDownloadUrlResponse(Long sourceId, String provider, String url, Instant expiresAt) {
}
