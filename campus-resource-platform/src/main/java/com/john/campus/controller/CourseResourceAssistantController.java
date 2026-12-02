package com.john.campus.controller;

import com.john.campus.common.ApiResponse;
import com.john.campus.dto.AssistantRecommendationRequestDTO;
import com.john.campus.service.impl.CourseResourceAssistantService;
import com.john.campus.vo.AssistantRecommendationsVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 课程资料助手接口，沿用现有 JWT 登录拦截。 */
@RestController
@RequestMapping("/api/v1/assistant")
public class CourseResourceAssistantController {

    private final CourseResourceAssistantService assistantService;

    public CourseResourceAssistantController(CourseResourceAssistantService assistantService) {
        this.assistantService = assistantService;
    }

    /** 校验学生需求并返回公开资料推荐。 */
    @PostMapping("/recommendations")
    public ApiResponse<AssistantRecommendationsVO> recommend(
            @Valid @RequestBody AssistantRecommendationRequestDTO request) {
        return ApiResponse.success(assistantService.recommend(request.question().strip()));
    }
}
