package com.nexus.ingestion.storage;

import com.nexus.common.exception.BizException;
import com.obs.services.ObsClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OBS 预签名下载验证（W-1）。createTemporarySignature 是 SDK 本地 HMAC 计算，不发网络请求，
 * 用假 AK/SK 即可覆盖：URL 形态、expiresAt 与 OBS Expires 一致、跨用户拒绝、TTL 钳制。
 * 实测 SDK 3.26.9 行为：域名后带 :443；对象键 URL 编码；Expires 为绝对 Unix 时间戳。
 */
class ObsStorageProviderTest {

    private static final String BUCKET = "nexus-test";
    private static final String KEY = "7/202611/5b0f0c1e.pdf";
    /** 允许的时钟误差：签名计算与断言之间相隔数秒内 */
    private static final long TOLERANCE_SECONDS = 30;

    private static final Pattern URL_SHAPE = Pattern.compile(
            "https://" + Pattern.quote(BUCKET) + "\\.obs\\.cn-north-4\\.myhuaweicloud\\.com(:443)?/"
                    + Pattern.quote(KEY) + "\\?.*");
    private static final Pattern EXPIRES = Pattern.compile("[?&]Expires=(-?\\d+)");

    private ObsStorageProvider provider;

    private ObsStorageProvider newProvider(long ttlSeconds) {
        return new ObsStorageProvider(
                new ObsClient("test-ak", "test-sk", "https://obs.cn-north-4.myhuaweicloud.com"), BUCKET, ttlSeconds);
    }

    @AfterEach
    void tearDown() {
        if (provider != null) {
            provider.close();
        }
    }

    @Test
    void presignBuildsGetLinkWhoseExpiryMatchesObsExpires() {
        provider = newProvider(600);
        Instant before = Instant.now();

        PresignedDownload link = provider.presignDownload(7L, KEY).orElseThrow();
        String url = link.url();

        assertTrue(URL_SHAPE.matcher(url).matches(), "应为桶虚拟主机域名 + 对象键，实际: " + redact(url));
        assertTrue(url.contains("Signature="), "应带 Signature");
        assertTrue(url.contains("AccessKeyId=test-ak"),
                "预签名 URL 内含 AK 标识，这是禁止其入日志/落库的原因");
        // 关键交叉校验：我们下发的 expiresAt 必须与 OBS 实际执行的 Expires 时间戳一致
        long obsExpires = Long.parseLong(group(EXPIRES, url));
        assertEquals(obsExpires, link.expiresAt().getEpochSecond(), "expiresAt 应等于 OBS Expires 时间戳");
        assertDurationAbout(before, link.expiresAt(), 600);
    }

    @Test
    void presignRejectsForeignUserKey() {
        provider = newProvider(600);

        BizException ex = assertThrows(BizException.class, () -> provider.presignDownload(8L, KEY));

        assertEquals("无权访问该文件", ex.getMessage());
    }

    @Test
    void ttlIsClampedToRange() {
        provider = newProvider(Long.MAX_VALUE);
        PresignedDownload tooLong = provider.presignDownload(7L, KEY).orElseThrow();
        assertDurationAbout(Instant.now(), tooLong.expiresAt(), ObsStorageProvider.MAX_PRESIGN_SECONDS);
        provider.close();

        provider = newProvider(0);
        PresignedDownload tooShort = provider.presignDownload(7L, KEY).orElseThrow();
        assertDurationAbout(Instant.now(), tooShort.expiresAt(), ObsStorageProvider.MIN_PRESIGN_SECONDS);
    }

    @Test
    void providerNameMatchesContract() {
        provider = newProvider(600);
        assertEquals("huawei-obs", provider.providerName());
    }

    private static void assertDurationAbout(Instant from, Instant to, long expectedSeconds) {
        long actual = to.getEpochSecond() - from.getEpochSecond();
        assertTrue(Math.abs(actual - expectedSeconds) <= TOLERANCE_SECONDS,
                "有效期应约 " + expectedSeconds + "s，实际 " + actual + "s");
    }

    private static String group(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        assertTrue(m.find(), "URL 应包含 " + pattern.pattern());
        return m.group(1);
    }

    /** 断言消息里只保留域名 + 路径，避免测试日志打印签名 */
    private static String redact(String url) {
        int q = url.indexOf('?');
        return q < 0 ? url : url.substring(0, q) + "?<redacted>";
    }
}
