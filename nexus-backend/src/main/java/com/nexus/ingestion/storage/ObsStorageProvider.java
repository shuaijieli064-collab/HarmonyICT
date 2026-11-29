package com.nexus.ingestion.storage;

import com.nexus.common.exception.BizException;
import com.nexus.common.result.ResultCode;
import com.obs.services.ObsClient;
import com.obs.services.model.HttpMethodEnum;
import com.obs.services.model.ObjectMetadata;
import com.obs.services.model.TemporarySignatureRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.UUID;

/**
 * 华为云 OBS 存储实现。配置 nexus.storage.type=obs 时激活（生产 profile）。
 * AK/SK 只走环境变量（规范 2.4），见 application-prod.yml 的 nexus.obs.* 占位符。
 * 预签名下载：见 {@link #presignDownload}；桶生命周期策略见 deploy/OBS-LIFECYCLE.md。
 */
@Component
@ConditionalOnProperty(name = "nexus.storage.type", havingValue = "obs")
public class ObsStorageProvider implements StorageProvider {

    private static final Logger log = LoggerFactory.getLogger(ObsStorageProvider.class);

    /** 预签名默认有效期 10 分钟：够"点开原文"用，泄漏面最小；钳制在 1 分钟~1 小时，防误配成长期直链 */
    static final long DEFAULT_PRESIGN_SECONDS = 600;
    static final long MIN_PRESIGN_SECONDS = 60;
    static final long MAX_PRESIGN_SECONDS = 3600;

    private final ObsClient obsClient;
    private final String bucket;
    private final long presignSeconds;

    @Autowired
    public ObsStorageProvider(@Value("${nexus.obs.endpoint}") String endpoint,
                              @Value("${nexus.obs.bucket}") String bucket,
                              @Value("${nexus.obs.access-key}") String accessKey,
                              @Value("${nexus.obs.secret-key}") String secretKey,
                              @Value("${nexus.obs.presign-ttl-seconds:600}") long presignTtlSeconds) {
        this(new ObsClient(accessKey, secretKey, endpoint), bucket, presignTtlSeconds);
        log.info("OBS 存储已启用: endpoint={}, bucket={}, presignTtl={}s", endpoint, bucket, presignTtlSeconds);
    }

    ObsStorageProvider(ObsClient obsClient, String bucket, long presignTtlSeconds) {
        this.obsClient = obsClient;
        this.bucket = bucket;
        this.presignSeconds = Math.max(MIN_PRESIGN_SECONDS, Math.min(MAX_PRESIGN_SECONDS, presignTtlSeconds));
    }

    @Override
    public String providerName() {
        return "huawei-obs";
    }

    @Override
    public String store(Long userId, String fileName, byte[] content) {
        String ext = fileName == null ? "" : fileName.substring(fileName.lastIndexOf('.') < 0
                ? 0 : fileName.lastIndexOf('.')).toLowerCase();
        String key = "%d/%s/%s%s".formatted(userId,
                LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMM")), UUID.randomUUID(), ext);
        try (ByteArrayInputStream in = new ByteArrayInputStream(content)) {
            ObjectMetadata metadata = new ObjectMetadata();
            metadata.setContentLength((long) content.length);
            obsClient.putObject(bucket, key, in, metadata);
            return key;
        } catch (IOException e) {
            log.error("OBS 写入失败: key={}", key, e);
            throw new BizException(ResultCode.FILE_STORE_FAILED);
        }
    }

    @Override
    public byte[] load(Long userId, String storageKey) {
        if (!owns(userId, storageKey)) {
            throw new BizException(ResultCode.FILE_STORE_FAILED, "无权访问该文件");
        }
        try (var in = obsClient.getObject(bucket, storageKey).getObjectContent()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new BizException(ResultCode.FILE_STORE_FAILED, "文件读取失败");
        }
    }

    /**
     * 预签名 GET 直链：SDK 本地计算 HMAC 签名，不发网络请求，不校验对象是否存在（点开时由 OBS 返回 404）。
     * 为什么只签 GET 不签 Content-Disposition 等头：签了头浏览器就必须原样带上，否则签名不匹配；
     * 不加头则浏览器按对象自身 Content-Type 内联展示（PDF 可直接预览），符合"引用点开原文"体验。
     * 红线：返回的 URL 内含 AccessKeyId 与 Signature，禁止写日志 / 落库 / 回传非归属用户。
     */
    @Override
    public Optional<PresignedDownload> presignDownload(Long userId, String storageKey) {
        if (!owns(userId, storageKey)) {
            throw new BizException(ResultCode.FILE_STORE_FAILED, "无权访问该文件");
        }
        long seconds = presignSeconds;
        TemporarySignatureRequest request = new TemporarySignatureRequest(HttpMethodEnum.GET, seconds);
        request.setBucketName(bucket);
        request.setObjectKey(storageKey);
        try {
            String signedUrl = obsClient.createTemporarySignature(request).getSignedUrl();
            return Optional.of(new PresignedDownload(signedUrl, Instant.now().plusSeconds(seconds)));
        } catch (RuntimeException e) {
            // 此时 URL 尚未生成，异常信息不含签名；只记 key 与异常，仍不记任何凭据
            log.error("OBS 预签名失败: key={}, error={}", storageKey, e.getMessage());
            throw new BizException(ResultCode.FILE_STORE_FAILED, "下载链接生成失败");
        }
    }

    @Override
    public boolean owns(Long userId, String storageKey) {
        return storageKey.startsWith(userId + "/");
    }

    @PreDestroy
    public void close() {
        try {
            obsClient.close();
        } catch (IOException e) {
            log.warn("OBS 客户端关闭异常: {}", e.getMessage());
        }
    }
}
