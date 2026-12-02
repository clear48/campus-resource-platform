package com.john.campus.service.impl;

import com.john.campus.dto.SearchResourceQueryDTO;
import com.john.campus.service.SearchService;
import com.john.campus.vo.AssistantRecommendationsVO;
import com.john.campus.vo.AssistantRecommendationsVO.Recommendation;
import com.john.campus.vo.AssistantRecommendationsVO.Status;
import com.john.campus.vo.SearchResourceVO;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** 通过模型提取检索条件，由现有公开检索决定可以推荐的资料。 */
@Service
public class CourseResourceAssistantService {

    private static final int RECOMMENDATION_LIMIT = 3;
    private static final int MAX_SEARCH_TEXT_LENGTH = 100;

    private final AssistantModelClient modelClient;
    private final SearchService searchService;

    public CourseResourceAssistantService(AssistantModelClient modelClient, SearchService searchService) {
        this.modelClient = modelClient;
        this.searchService = searchService;
    }

    /** 从受限检索条件生成最多三条推荐，无法继续时返回对应页面状态。 */
    public AssistantRecommendationsVO recommend(String question) {
        Optional<AssistantModelClient.Intent> parsed = modelClient.parseIntent(question);
        if (parsed.isEmpty()) {
            return new AssistantRecommendationsVO(Status.UNAVAILABLE, List.of());
        }

        AssistantModelClient.Intent intent = parsed.get();
        SearchResourceQueryDTO query = new SearchResourceQueryDTO();
        query.setKeyword(normalize(intent.keyword()));
        query.setCourseName(normalize(intent.courseName()));
        query.setResourceType(intent.resourceType());
        query.setPageSize(RECOMMENDATION_LIMIT);

        if (invalidSearchText(query.getKeyword()) || invalidSearchText(query.getCourseName())
                || !query.isResourceTypeValid()) {
            return new AssistantRecommendationsVO(Status.UNAVAILABLE, List.of());
        }
        // 仅靠资料类型无法定位学生要找的内容，避免返回泛化的全库结果。
        if (query.getKeyword() == null && query.getCourseName() == null) {
            return new AssistantRecommendationsVO(Status.NEEDS_CLARIFICATION, List.of());
        }

        List<Recommendation> recommendations = searchService.searchResourcesWithoutKeywordTracking(query)
                .records().stream()
                .limit(RECOMMENDATION_LIMIT)
                .map(resource -> toRecommendation(resource, query))
                .toList();
        Status status = recommendations.isEmpty() ? Status.NO_MATCH : Status.MATCHED;
        return new AssistantRecommendationsVO(status, recommendations);
    }

    private static String normalize(String value) {
        return StringUtils.hasText(value) ? value.strip() : null;
    }

    /** 模型输出按字面条件查询，排除 LIKE 通配符及转义符。 */
    private static boolean invalidSearchText(String value) {
        return value != null && (value.length() > MAX_SEARCH_TEXT_LENGTH
                || value.indexOf('%') >= 0 || value.indexOf('_') >= 0 || value.indexOf('\\') >= 0);
    }

    /** 推荐依据来自公开资料字段和实际执行的筛选条件。 */
    private static Recommendation toRecommendation(SearchResourceVO resource, SearchResourceQueryDTO query) {
        List<String> reasons = new ArrayList<>();
        if (query.getKeyword() != null) {
            reasons.add("资料信息匹配关键词「" + query.getKeyword() + "」");
        }
        if (query.getCourseName() != null) {
            reasons.add("所属课程「" + resource.courseName() + "」符合筛选条件");
        }
        if (query.getResourceType() != null) {
            reasons.add("符合所选资料类型");
        }
        return new Recommendation(resource.resourceId(), resource.title(), resource.courseName(),
                String.join("，", reasons) + "。");
    }
}
