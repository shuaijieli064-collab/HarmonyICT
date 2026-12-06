package com.nexus.ingestion.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.nexus.common.exception.BizException;
import com.nexus.common.result.PageResult;
import com.nexus.common.result.ResultCode;
import com.nexus.ingestion.pipeline.ExtractionPipelineService;
import com.nexus.ingestion.storage.StorageProvider;
import com.nexus.world.dto.SourceDownloadUrlResponse;
import com.nexus.world.dto.SourceResponse;
import com.nexus.world.entity.WorldSource;
import com.nexus.world.mapper.WorldSourceMapper;
import com.nexus.ingestion.service.SourceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 来源服务实现。
 * 校验以扩展名白名单为主（契约 4.1），双保险再查 contentType；大小限制 20MB。
 */
@Service
public class SourceServiceImpl implements SourceService {

    private static final Logger log = LoggerFactory.getLogger(SourceServiceImpl.class);

    private static final long MAX_FILE_SIZE = 20L * 1024 * 1024;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("pdf", "docx", "xlsx", "txt", "md", "png", "jpg", "jpeg");
    /**
     * P1-5 双保险：扩展名 → 期望 Content-Type 白名单（客户端可伪造 contentType，此处拦截明显错配；
     * octet-stream 兜底：docx/xlsx 等二进制格式部分客户端不识别时以此上传）。
     */
    private static final Map<String, Set<String>> EXPECTED_CONTENT_TYPES = Map.of(
            "pdf", Set.of("application/pdf", "application/octet-stream"),
            "docx", Set.of("application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/octet-stream"),
            "xlsx", Set.of("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "application/octet-stream"),
            "txt", Set.of("text/plain", "application/octet-stream"),
            "md", Set.of("text/plain", "text/markdown", "application/octet-stream"),
            "png", Set.of("image/png", "application/octet-stream"),
            "jpg", Set.of("image/jpeg", "application/octet-stream"),
            "jpeg", Set.of("image/jpeg", "application/octet-stream"));
    /** 不支持预签名的存储实现回退到该路径（SourceController content 端点），只返回相对路径不拼主机名 */
    private static final String CONTENT_PATH_PATTERN = "/api/v1/sources/%d/content";

    private final WorldSourceMapper sourceMapper;
    private final StorageProvider storageProvider;
    private final ExtractionPipelineService extractionPipelineService;

    public SourceServiceImpl(WorldSourceMapper sourceMapper, StorageProvider storageProvider,
                             ExtractionPipelineService extractionPipelineService) {
        this.sourceMapper = sourceMapper;
        this.storageProvider = storageProvider;
        this.extractionPipelineService = extractionPipelineService;
    }

    @Override
    public SourceResponse upload(Long userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ResultCode.FILE_EMPTY);
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new BizException(ResultCode.FILE_TOO_LARGE);
        }
        String fileName = file.getOriginalFilename();
        String ext = extensionOf(fileName);
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            throw new BizException(ResultCode.FILE_TYPE_UNSUPPORTED);
        }
        // P1-5 双保险第一层：contentType 与扩展名白名单比对，错配即拒（伪装扩展名上传任意内容）
        verifyContentType(ext, file.getContentType());

        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new BizException(ResultCode.FILE_STORE_FAILED, "文件内容读取失败");
        }
        // P1-5 双保险第二层：图片类按魔数校验真实内容（.exe 改名 .png/.jpeg 被拒）
        verifyImageMagicBytes(ext, content);
        String storageKey = storageProvider.store(userId, fileName, content);

        Instant now = Instant.now();
        WorldSource source = new WorldSource();
        source.setUserId(userId);
        source.setSourceType("upload");
        source.setFileName(fileName);
        source.setObsKey(storageKey);
        source.setMimeType(file.getContentType());
        source.setFileSize(file.getSize());
        // PR #1 review 拍板补列：sha256 供去重/比对，page_count 由 OCR/解析回填
        source.setSha256(sha256Hex(content));
        source.setUploadedAt(now);
        source.setStatus("pending");
        source.setCreatedAt(now);
        source.setUpdatedAt(now);
        sourceMapper.insert(source);
        log.info("文件上传成功: userId={}, sourceId={}, key={}, provider={}",
                userId, source.getId(), storageKey, storageProvider.providerName());
        // 阶段四联调：上传落库后异步触发抽取编排（pending → parsing → parsed/failed，供 C 轮询 facts）
        extractionPipelineService.processAsync(userId, source.getId());
        return SourceResponse.from(source);
    }

    @Override
    public PageResult<SourceResponse> list(Long userId, String status, int page, int pageSize) {
        LambdaQueryWrapper<WorldSource> wrapper = new LambdaQueryWrapper<WorldSource>()
                .eq(WorldSource::getUserId, userId)
                .eq(status != null && !status.isBlank(), WorldSource::getStatus, status)
                .orderByDesc(WorldSource::getCreatedAt);
        IPage<WorldSource> result = sourceMapper.selectPage(WorldEntityPageHelper.clampPage(page, pageSize), wrapper);
        List<SourceResponse> records = result.getRecords().stream().map(SourceResponse::from).toList();
        return PageResult.of(records, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public SourceResponse get(Long userId, Long sourceId) {
        return SourceResponse.from(requireSource(userId, sourceId));
    }

    @Override
    public byte[] loadFile(Long userId, Long sourceId) {
        WorldSource source = requireSource(userId, sourceId);
        return storageProvider.load(userId, source.getObsKey());
    }

    @Override
    public SourceDownloadUrlResponse getDownloadUrl(Long userId, Long sourceId) {
        WorldSource source = requireSource(userId, sourceId);
        return storageProvider.presignDownload(userId, source.getObsKey())
                .map(link -> new SourceDownloadUrlResponse(sourceId, storageProvider.providerName(),
                        link.url(), link.expiresAt()))
                // 本地磁盘等不支持预签名：回退到需认证的流式下载路径，前端 fetch 带 token 后 blob 打开
                .orElseGet(() -> new SourceDownloadUrlResponse(sourceId, storageProvider.providerName(),
                        CONTENT_PATH_PATTERN.formatted(sourceId), null));
    }

    private WorldSource requireSource(Long userId, Long sourceId) {
        WorldSource source = sourceMapper.selectOne(new LambdaQueryWrapper<WorldSource>()
                .eq(WorldSource::getId, sourceId)
                .eq(WorldSource::getUserId, userId));
        if (source == null) {
            throw new BizException(ResultCode.RESOURCE_NOT_FOUND);
        }
        return source;
    }

    private String extensionOf(String fileName) {
        int dot = fileName == null ? -1 : fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private void verifyContentType(String ext, String contentType) {
        Set<String> expected = EXPECTED_CONTENT_TYPES.get(ext);
        if (expected == null || contentType == null
                || !expected.contains(contentType.toLowerCase(Locale.ROOT))) {
            throw new BizException(ResultCode.FILE_TYPE_UNSUPPORTED, "文件内容类型与扩展名不匹配: " + ext);
        }
    }

    private void verifyImageMagicBytes(String ext, byte[] content) {
        if ("png".equals(ext)) {
            if (content.length < 8 || (content[0] & 0xFF) != 0x89 || content[1] != 0x50
                    || content[2] != 0x4E || content[3] != 0x47) {
                throw new BizException(ResultCode.FILE_TYPE_UNSUPPORTED, "文件内容不是合法的 PNG 图片");
            }
        } else if ("jpg".equals(ext) || "jpeg".equals(ext)) {
            if (content.length < 3 || (content[0] & 0xFF) != 0xFF
                    || (content[1] & 0xFF) != 0xD8 || (content[2] & 0xFF) != 0xFF) {
                throw new BizException(ResultCode.FILE_TYPE_UNSUPPORTED, "文件内容不是合法的 JPEG 图片");
            }
        }
    }

    private String sha256Hex(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest(content)) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            // JDK 必带 SHA-256，该分支理论不可达；防御式转存储异常
            throw new BizException(ResultCode.FILE_STORE_FAILED);
        }
    }
}