package com.john.campus.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 学生提交给课程资料助手的单轮检索需求。 */
public record AssistantRecommendationRequestDTO(
        @NotBlank(message = "请输入想查找的资料")
        @Size(max = 240, message = "资料需求长度不能超过 240")
        String question) {
}
