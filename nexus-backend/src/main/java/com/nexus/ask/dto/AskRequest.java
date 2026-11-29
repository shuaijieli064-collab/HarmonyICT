package com.nexus.ask.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 问答请求，契约见 docs/final-version-sprint.md 第 1 节（冻结）。
 */
public record AskRequest(

        @NotBlank(message = "question 不能为空")
        @Size(max = 500, message = "question 长度须不超过 500")
        String question) {
}
