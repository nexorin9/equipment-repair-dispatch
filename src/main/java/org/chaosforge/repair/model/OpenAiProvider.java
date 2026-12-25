package org.chaosforge.repair.model;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.json.Json;
import org.chaosforge.repair.json.JsonParser;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 默认 Provider：OpenAI-compatible {@code /chat/completions}，凭据只从环境变量读。 */
public final class OpenAiProvider implements Provider {

    private final String baseUrl;
    private final String apiKey;
    private final HttpTransport transport;

    public OpenAiProvider(AppConfig config, HttpTransport transport) {
        this.baseUrl = config.get(AppConfig.MODEL_BASE_URL);
        this.apiKey = config.get(AppConfig.MODEL_API_KEY);
        this.transport = transport;
    }

    @Override
    public String name() {
        return "openai-compatible";
    }

    @Override
    public ChatResponse chat(ChatRequest request) {
        if (baseUrl == null || apiKey == null) {
            throw new HttpTransport.TransportException("UNCONFIGURED", "模型未配置：缺 MODEL_BASE_URL 或 MODEL_API_KEY");
        }
        Json.Arr messages = Json.arr();
        for (Message m : request.messages()) {
            messages.add(Json.obj().put("role", m.role()).put("content", m.content()));
        }
        Json.Obj body = Json.obj()
                .put("model", request.model())
                .put("messages", messages)
                .put("temperature", 0)
                .put("response_format", request.responseFormat());
        HttpTransport.Response response = transport.send("POST", baseUrl + "/chat/completions",
                Map.of("Authorization", "Bearer " + apiKey, "Content-Type", "application/json"),
                body.toString(), Duration.ofMillis(request.timeoutMs()));
        if (response.status() == 401 || response.status() == 403) {
            throw new HttpTransport.TransportException("AUTH", "模型未授权：HTTP " + response.status());
        }
        if (response.status() >= 500) {
            throw new HttpTransport.TransportException("HTTP_5XX", "模型服务错误：HTTP " + response.status());
        }
        if (response.status() >= 400) {
            throw new HttpTransport.TransportException("HTTP_4XX",
                    "模型请求被拒绝：HTTP " + response.status() + " :: " + response.body());
        }
        Map<String, Object> parsed = JsonParser.object(response.body());
        @SuppressWarnings("unchecked")
        List<Object> choices = (List<Object>) parsed.getOrDefault("choices", List.of());
        if (choices.isEmpty()) {
            throw new IllegalStateException("模型响应缺少 choices");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> first = (Map<String, Object>) choices.get(0);
        @SuppressWarnings("unchecked")
        Map<String, Object> message = (Map<String, Object>) first.get("message");
        Object content = message == null ? null : message.get("content");
        if (content instanceof String s) {
            return new ChatResponse(s, token(parsed, "prompt_tokens"), token(parsed, "completion_tokens"));
        }
        return new ChatResponse(String.valueOf(content), token(parsed, "prompt_tokens"),
                token(parsed, "completion_tokens"));
    }

    private static Integer token(Map<String, Object> parsed, String key) {
        Object usage = parsed.get("usage");
        if (usage instanceof Map<?, ?> map && map.get(key) instanceof Number n) {
            return n.intValue();
        }
        return null;
    }
}
