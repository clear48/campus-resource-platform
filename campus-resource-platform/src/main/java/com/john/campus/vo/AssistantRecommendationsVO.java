package com.john.campus.vo;

import java.util.List;

/** 助手查询结果，帮助页面区分空结果、需补充条件和模型故障。 */
public record AssistantRecommendationsVO(Status status, List<Recommendation> recommendations) {

    public enum Status {
        MATCHED,
        NO_MATCH,
        NEEDS_CLARIFICATION,
        UNAVAILABLE
    }

    /** ID 和展示内容来自已审核的公开检索结果。 */
    public record Recommendation(Long resourceId, String title, String courseName, String reason) {
    }
}
