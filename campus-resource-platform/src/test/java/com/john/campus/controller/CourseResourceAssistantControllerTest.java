package com.john.campus.controller;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.john.campus.common.ErrorCode;
import com.john.campus.common.JwtClaims;
import com.john.campus.common.JwtUtils;
import com.john.campus.config.WebMvcConfig;
import com.john.campus.exception.GlobalExceptionHandler;
import com.john.campus.interceptor.JwtAuthenticationInterceptor;
import com.john.campus.service.impl.CourseResourceAssistantService;
import com.john.campus.vo.AssistantRecommendationsVO;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 通过真实 MVC 配置验证模型调用的登录边界、请求校验和响应协议。
 */
@WebMvcTest(CourseResourceAssistantController.class)
@Import({WebMvcConfig.class, JwtAuthenticationInterceptor.class, GlobalExceptionHandler.class})
class CourseResourceAssistantControllerTest {

    private static final String PATH = "/api/v1/assistant/recommendations";
    private static final String STUDENT_TOKEN = "assistant-controller-student";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CourseResourceAssistantService assistant;

    @MockitoBean
    private JwtUtils jwtUtils;

    @MockitoBean
    private StringRedisTemplate redisTemplate;

    @BeforeEach
    void setUpStudentToken() {
        LocalDateTime now = LocalDateTime.now();
        when(jwtUtils.parseToken(STUDENT_TOKEN)).thenReturn(
                new JwtClaims(10001L, 1, "assistant-test-jti", now.minusMinutes(1), now.plusHours(1)));
        when(redisTemplate.hasKey(anyString())).thenReturn(false);
    }

    @Test
    void shouldRejectAnonymousRequestBeforeCallingAssistant() throws Exception {
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"找数据库索引笔记"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ErrorCode.UNAUTHORIZED.getCode()));
        verifyNoInteractions(assistant);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 241})
    void shouldRejectBlankOrOverlongQuestion(int questionLength) throws Exception {
        String question = "索".repeat(questionLength);
        mockMvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + STUDENT_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"" + question + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_ERROR.getCode()));
        verifyNoInteractions(assistant);
    }

    @Test
    void shouldReturnRecommendationForStudent() throws Exception {
        String question = "找数据库索引笔记";
        when(assistant.recommend(question)).thenReturn(new AssistantRecommendationsVO(
                AssistantRecommendationsVO.Status.MATCHED,
                List.of(new AssistantRecommendationsVO.Recommendation(203L, "索引笔记", "数据库原理", "关键词匹配索引"))));

        mockMvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + STUDENT_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"找数据库索引笔记"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("MATCHED"))
                .andExpect(jsonPath("$.data.recommendations[0].resourceId").value(203))
                .andExpect(jsonPath("$.data.recommendations[0].reason").value("关键词匹配索引"));
    }
}
