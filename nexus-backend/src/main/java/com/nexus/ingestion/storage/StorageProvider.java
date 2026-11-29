package com.nexus.ingestion.storage;

import java.util.Optional;

/**
 * 对象存储抽象接口。
 * 为什么抽接口：本地开发无 OBS 凭证也要跑通上传闭环，生产切华为云 OBS，
 * 与 AI Provider 同款"面向接口"模式（规范第 6 节思想，业务层不耦合具体存储 SDK）。
 */
public interface StorageProvider {

    /** 存储实现标识，如 local / huawei-obs */
    String providerName();

    /**
     * 存储文件并返回存储键（写入 world_sources.obs_key，下载/删除按此键定位）。
     *
     * @param userId   归属用户，用于 key 前缀隔离
     * @param fileName 原始文件名
     * @param content  文件内容
     * @return 存储键
     */
    String store(Long userId, String fileName, byte[] content);

    /** 按存储键读取内容（联调阶段下载预览用） */
    byte[] load(Long userId, String storageKey);

    /** 存储键是否属于该用户（下载前校验，防止跨用户读文件） */
    boolean owns(Long userId, String storageKey);

    /**
     * 生成短时效下载直链（可选能力，W-1 / api-specification 4.5）。
     * 为什么是 default + Optional：本地磁盘实现没有"签名"概念，不该被迫抛异常或返回假 URL；
     * 调用方拿不到直链时回退 load() 流式下载，接口既有实现零改动。
     * 实现必须先做归属校验：存储键不属于该用户一律拒绝（红线 4）。
     *
     * @return 直链；实现不支持时返回 {@link Optional#empty()}
     */
    default Optional<PresignedDownload> presignDownload(Long userId, String storageKey) {
        return Optional.empty();
    }
}