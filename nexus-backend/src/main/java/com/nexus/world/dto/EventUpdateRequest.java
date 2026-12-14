package com.nexus.world.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;

/**
 * 事件更新请求（12-14 增补契约 6.2，审查问题 #2）。
 * 全部字段可选，仅更新非空字段；eventType 校验沿用 6 值枚举；entityId 传入时校验实体归属。
 */
public record EventUpdateRequest(

        @Pattern(regexp = "education|career|asset|health|contract|other", message = "eventType 取值非法")
        String eventType,

        @Size(max = 255, message = "title 长度须不超过 255")
        String title,

        @Size(max = 4096, message = "description 长度须不超过 4096")
        String description,

        Instant occurredAt,

        Long entityId) {
}
