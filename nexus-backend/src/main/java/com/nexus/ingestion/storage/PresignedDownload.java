package com.nexus.ingestion.storage;

import java.time.Instant;

/**
 * 短时效下载直链（预签名 URL）。
 * 为什么只给 url + expiresAt：调用方（前端引用点开原文）只需知道"去哪拿、什么时候过期"，
 * 签名细节不下发；过期后由调用方重新向 StorageProvider 申请。
 *
 * @param url       直链。OBS 实现内含 AK 标识与派生签名，禁止写日志、禁止落库（红线 3）
 * @param expiresAt 直链失效时间
 */
public record PresignedDownload(String url, Instant expiresAt) {
}
