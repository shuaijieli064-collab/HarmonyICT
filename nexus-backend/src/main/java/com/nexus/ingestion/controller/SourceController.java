package com.nexus.ingestion.controller;

import com.nexus.auth.UserContext;
import com.nexus.common.result.PageResult;
import com.nexus.common.result.Result;
import com.nexus.ingestion.dto.ExtractionConfirmRequest;
import com.nexus.ingestion.dto.ExtractionConfirmResponse;
import com.nexus.ingestion.dto.ExtractionPreviewResponse;
import com.nexus.ingestion.pipeline.ExtractionPipelineService;
import com.nexus.ingestion.service.SourceService;
import com.nexus.world.dto.SourceDownloadUrlResponse;
import com.nexus.world.dto.SourceResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 资料来源接口，契约见 api-specification.md 4 节；
 * 抽取预览/确认（12-14 增补契约 6.1）委托 ExtractionPipelineService。
 */
@RestController
@RequestMapping("/api/v1/sources")
public class SourceController {

    private final SourceService sourceService;
    private final ExtractionPipelineService extractionPipelineService;

    public SourceController(SourceService sourceService, ExtractionPipelineService extractionPipelineService) {
        this.sourceService = sourceService;
        this.extractionPipelineService = extractionPipelineService;
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<SourceResponse> upload(@RequestParam("file") MultipartFile file) {
        return Result.ok(sourceService.upload(UserContext.get(), file));
    }

    @GetMapping
    public Result<PageResult<SourceResponse>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String status) {
        return Result.ok(sourceService.list(UserContext.get(), status, page, pageSize));
    }

    @GetMapping("/{id}")
    public Result<SourceResponse> get(@PathVariable Long id) {
        return Result.ok(sourceService.get(UserContext.get(), id));
    }

    /**
     * 抽取预览（契约 6.1）：仅 pending_review 来源可调，返回待入库事实/事件快照与告警。
     */
    @GetMapping("/{id}/extraction-preview")
    public Result<ExtractionPreviewResponse> extractionPreview(@PathVariable Long id) {
        return Result.ok(extractionPipelineService.preview(UserContext.get(), id));
    }

    /**
     * 抽取确认/丢弃（契约 6.1）：confirm 按预览结果落库，discard 丢弃（分片保留）。
     */
    @PostMapping("/{id}/confirm-extraction")
    public Result<ExtractionConfirmResponse> confirmExtraction(
            @PathVariable Long id, @Valid @RequestBody ExtractionConfirmRequest request) {
        return Result.ok(extractionPipelineService.confirm(UserContext.get(), id, request.action()));
    }

    @GetMapping("/{id}/content")
    public ResponseEntity<byte[]> content(@PathVariable Long id) {
        byte[] content = sourceService.loadFile(UserContext.get(), id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(content);
    }

    /**
     * 原文下载直链（契约 4.5）：云上为 OBS 预签名 URL，本地为需认证的 content 相对路径。
     * 响应体含短时效签名，禁止被任何日志/拦截器打印响应体（红线 3）。
     */
    @GetMapping("/{id}/download-url")
    public Result<SourceDownloadUrlResponse> downloadUrl(@PathVariable Long id) {
        return Result.ok(sourceService.getDownloadUrl(UserContext.get(), id));
    }
}
