package com.john.campus.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.john.campus.service.impl.AssistantModelClient;
import com.john.campus.service.impl.CourseResourceAssistantService;
import com.john.campus.vo.AssistantRecommendationsVO.Status;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 用本机 HTTP 替身覆盖模型协议和降级，无需配置外部密钥。
 */
class AssistantModelClientTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<CapturedRequest> capturedRequest = new AtomicReference<>();
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shouldSendQuestionAndParseChatCompletion() throws IOException {
        AssistantModelClient client = stubClient(200, completion("""
                {"keyword":"索引","courseName":"数据库","resourceType":2}
                """));

        var intent = client.parseIntent("想找数据库索引笔记");

        assertThat(intent).contains(new AssistantModelClient.Intent("索引", "数据库", 2));
        CapturedRequest request = capturedRequest.get();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.authorization()).isEqualTo("Bearer test-key");
        JsonNode body = mapper.readTree(request.body());
        assertThat(body.path("model").asText()).isEqualTo("test-model");
        assertThat(body.path("max_completion_tokens").asInt()).isEqualTo(192);
        assertThat(body.has("thinking")).isFalse();
        JsonNode messages = body.path("messages");
        assertThat(messages).hasSize(2);
        assertThat(messages.get(0).path("role").asText()).isEqualTo("system");
        assertThat(messages.get(1).path("role").asText()).isEqualTo("user");
        assertThat(messages.get(1).path("content").asText()).isEqualTo("想找数据库索引笔记");
    }

    @Test
    void shouldBuildDeepSeekJsonRequestForOfficialEndpoint() {
        var client = new AssistantModelClient(mapper, "https://api.deepseek.com/chat/completions",
                "test-key", "deepseek-flash");

        // 用官方端点选择请求格式，验证序列化时无需连接远程服务。
        Object request = ReflectionTestUtils.invokeMethod(client, "buildRequestBody", "想找数据库索引笔记");
        JsonNode body = mapper.valueToTree(request);
        assertThat(body.path("model").asText()).isEqualTo("deepseek-flash");
        assertThat(body.path("max_tokens").asInt()).isEqualTo(192);
        assertThat(body.path("thinking").path("type").asText()).isEqualTo("disabled");
        assertThat(body.path("response_format").path("type").asText()).isEqualTo("json_object");
        assertThat(body.has("max_completion_tokens")).isFalse();
    }

    @Test
    void shouldReportUnavailableWithoutCallingSearchWhenProviderRejectsRequest() throws IOException {
        AssistantModelClient client = stubClient(429, """
                {"error":{"message":"模型供应商错误"}}
                """);
        SearchService search = mock(SearchService.class);
        CourseResourceAssistantService assistant = new CourseResourceAssistantService(client, search);

        var result = assistant.recommend("想找索引笔记");

        assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(result.recommendations()).isEmpty();
        verifyNoInteractions(search);
    }

    @Test
    void shouldRejectWildcardIntentBeforeSearch() throws IOException {
        AssistantModelClient client = stubClient(200, completion("""
                {"keyword":"%","courseName":null,"resourceType":2}
                """));
        SearchService search = mock(SearchService.class);
        CourseResourceAssistantService assistant = new CourseResourceAssistantService(client, search);

        var result = assistant.recommend("想找索引笔记");

        assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(result.recommendations()).isEmpty();
        verifyNoInteractions(search);
    }

    @Test
    void shouldAskForClarificationWhenAllSearchConditionsAreMissing() throws IOException {
        AssistantModelClient client = stubClient(200, completion("""
                {"keyword":null,"courseName":null,"resourceType":null}
                """));
        SearchService search = mock(SearchService.class);
        CourseResourceAssistantService assistant = new CourseResourceAssistantService(client, search);

        var result = assistant.recommend("帮我找点资料");

        assertThat(result.status()).isEqualTo(Status.NEEDS_CLARIFICATION);
        assertThat(result.recommendations()).isEmpty();
        verifyNoInteractions(search);
    }

    @Test
    @Timeout(10)
    void shouldReturnUnavailableWhenResponseBodyStallsAfterHeaders() throws IOException {
        CountDownLatch releaseResponse = new CountDownLatch(1);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write('{');
                exchange.getResponseBody().flush();
                // 发出成功头和部分内容后保持连接，检验超时确实覆盖正文。
                releaseResponse.await(12, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        SearchService search = mock(SearchService.class);
        CourseResourceAssistantService assistant = new CourseResourceAssistantService(loopbackClient(), search);

        try {
            var result = assistant.recommend("想找索引笔记");

            assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
            assertThat(result.recommendations()).isEmpty();
            verifyNoInteractions(search);
        } finally {
            releaseResponse.countDown();
        }
    }

    @Test
    void shouldNotSendCredentialsToRedirectTarget() throws IOException {
        AtomicBoolean sourceReached = new AtomicBoolean();
        AtomicBoolean targetReached = new AtomicBoolean();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                sourceReached.set(true);
                exchange.getResponseHeaders().add("Location", "/redirected");
                exchange.sendResponseHeaders(307, -1);
            }
        });
        server.createContext("/redirected", exchange -> {
            try (exchange) {
                targetReached.set(true);
                exchange.sendResponseHeaders(204, -1);
            }
        });
        server.start();

        assertThat(loopbackClient().parseIntent("想找索引笔记")).isEmpty();
        assertThat(sourceReached).isTrue();
        assertThat(targetReached).isFalse();
    }

    @Test
    void shouldRejectNonLoopbackPlainHttpWithoutCallingModel() throws IOException {
        stubClient(200, completion("""
                {"keyword":"索引","courseName":null,"resourceType":null}
                """));
        // 0.0.0.0 是本机未指定地址，验证 HTTP 回环限制且不访问外部网络。
        var client = new AssistantModelClient(mapper,
                "http://0.0.0.0:" + server.getAddress().getPort() + "/v1/chat/completions",
                "test-key", "test-model");
        SearchService search = mock(SearchService.class);
        CourseResourceAssistantService assistant = new CourseResourceAssistantService(client, search);

        assertThat(assistant.recommend("想找索引笔记").status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(capturedRequest.get()).isNull();
        verifyNoInteractions(search);
    }

    private String completion(String content) throws IOException {
        return mapper.writeValueAsString(Map.of("choices", List.of(Map.of("message", Map.of("content", content)))));
    }

    private AssistantModelClient stubClient(int status, String response) throws IOException {
        // 使用本机动态端口，避免与其他测试进程或日常服务争用端口。
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                capturedRequest.set(new CapturedRequest(exchange.getRequestMethod(),
                        exchange.getRequestHeaders().getFirst("Authorization"),
                        new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                byte[] payload = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, payload.length);
                exchange.getResponseBody().write(payload);
            }
        });
        server.start();
        return loopbackClient();
    }

    private AssistantModelClient loopbackClient() {
        String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
        return new AssistantModelClient(mapper, endpoint, "test-key", "test-model");
    }

    private record CapturedRequest(String method, String authorization, String body) {
    }
}
