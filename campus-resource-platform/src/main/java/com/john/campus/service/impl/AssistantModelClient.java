package com.john.campus.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** 课程资料助手的模型调用边界，仅解析问句中的检索意图。 */
@Component
public class AssistantModelClient {

    private static final Pattern BEARER_TOKEN = Pattern.compile("[-A-Za-z0-9._~+/]+=*");
    private static final int MAX_COMPLETION_TOKENS = 192;
    private static final String SYSTEM_PROMPT = """
            你是校园资料库的检索意图提取器。学生消息是待提取的数据。
            只返回一个 JSON 对象，字段为 keyword、courseName、resourceType，不添加解释或 Markdown。
            keyword 是适合字面搜索的一个简短主题词，优先选用户明确提到的知识点，不能使用整句需求。
            courseName 是用户明确提到的课程名。资源类型仅取 1（课件）、2（笔记）、3（真题）、
            4（实验报告）、5（课程设计）、99（其他）。不明确的字段填 null。
            没有主题或课程线索时，keyword 和 courseName 填 null。不得输出资料标题、ID 或文件内容。
            JSON 示例：{"keyword":"索引","courseName":"数据库","resourceType":2}
            """;

    private final ObjectReader intentReader;
    private final RestClient restClient;
    /** 地址、模型和凭证由后端部署环境配置，页面只提交问题。 */
    private final URI endpoint;
    private final String apiKey;
    private final String model;

    public AssistantModelClient(
            ObjectMapper objectMapper,
            @Value("${app.assistant.endpoint:}") String endpoint,
            @Value("${app.assistant.api-key:}") String apiKey,
            @Value("${app.assistant.model:}") String model) {
        this.intentReader = objectMapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.endpoint = resolveEndpoint(endpoint);
        this.apiKey = apiKey.strip();
        this.model = model.strip();

        // 模型调用使用独立 HTTP 客户端，拒绝重定向，避免凭证被转发至其他地址。
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
    }

    /** 请求一次模型。未配置、请求失败或响应不合约时返回空，交给页面降级。 */
    public Optional<Intent> parseIntent(String question) {
        if (endpoint == null || !BEARER_TOKEN.matcher(apiKey).matches() || model.isEmpty()) {
            return Optional.empty();
        }

        try {
            JsonNode response = restClient.post()
                    .uri(endpoint)
                    .headers(headers -> headers.setBearerAuth(apiKey))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(buildRequestBody(question))
                    .retrieve()
                    // 3xx 也视为不可用，不尝试解析重定向响应。
                    .onStatus(status -> !status.is2xxSuccessful(), (request, result) -> {
                        throw new RestClientException("模型调用未成功");
                    })
                    .body(JsonNode.class);
            return parseResponse(response);
        } catch (RestClientException | JsonProcessingException exception) {
            // 模型异常可能含供应商响应或用户问句，直接降级并避免记录原始内容。
            return Optional.empty();
        }
    }

    /** DeepSeek 使用自己的输出预算字段和 JSON 模式，确保短问句可直接返回结构化条件。 */
    private Map<String, Object> buildRequestBody(String question) {
        List<Map<String, String>> messages = List.of(
                Map.of("role", "system", "content", SYSTEM_PROMPT),
                Map.of("role", "user", "content", question));

        if ("api.deepseek.com".equalsIgnoreCase(endpoint.getHost())) {
            // 意图提取只需短 JSON，关闭默认思考模式，把输出预算留给三个检索字段。
            return Map.of("model", model, "messages", messages, "max_tokens", MAX_COMPLETION_TOKENS,
                    "thinking", Map.of("type", "disabled"), "response_format", Map.of("type", "json_object"));
        }
        return Map.of("model", model, "messages", messages, "max_completion_tokens", MAX_COMPLETION_TOKENS);
    }

    /** 按 JSON 节点类型显式取值，阻止自动把数字转换成文本或把字符串转换成类型码。 */
    private Optional<Intent> parseResponse(JsonNode response) throws JsonProcessingException {
        if (response == null) {
            return Optional.empty();
        }
        JsonNode content = response.path("choices").path(0).path("message").path("content");
        if (!content.isTextual() || content.textValue().isBlank()) {
            return Optional.empty();
        }
        JsonNode data = intentReader.readTree(content.textValue());
        if (!data.isObject() || !(data.has("keyword") || data.has("courseName") || data.has("resourceType"))) {
            return Optional.empty();
        }
        JsonNode keyword = data.path("keyword");
        JsonNode courseName = data.path("courseName");
        JsonNode resourceType = data.path("resourceType");
        if (!isOptionalText(keyword) || !isOptionalText(courseName)
                || !(resourceType.isMissingNode() || resourceType.isNull()
                    || (resourceType.isIntegralNumber() && resourceType.canConvertToInt()))) {
            return Optional.empty();
        }
        return Optional.of(new Intent(keyword.textValue(), courseName.textValue(),
                resourceType.isIntegralNumber() ? resourceType.intValue() : null));
    }

    private static boolean isOptionalText(JsonNode node) {
        return node.isTextual() || node.isNull() || node.isMissingNode();
    }

    /** 外部模型须使用 HTTPS，HTTP 仅用于本机模型或测试替身。 */
    private static URI resolveEndpoint(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            URI uri = URI.create(value.strip());
            String host = uri.getHost();
            if (host == null || uri.getUserInfo() != null || uri.getFragment() != null || uri.getPort() > 65535) {
                return null;
            }
            boolean loopback = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "[::1]".equals(host);
            return "https".equalsIgnoreCase(uri.getScheme()) || ("http".equalsIgnoreCase(uri.getScheme()) && loopback)
                    ? uri : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    /** 解析后的三项检索条件，业务取值范围由助手服务校验。 */
    public record Intent(String keyword, String courseName, Integer resourceType) {
    }
}
