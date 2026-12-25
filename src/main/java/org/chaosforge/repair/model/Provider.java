package org.chaosforge.repair.model;

import java.util.List;
import java.util.Map;

/** Provider 抽象：结构化输出与健康检查；业务层只见 ModelGateway。 */
public interface Provider {

    record Message(String role, String content) {
    }

    record ChatRequest(String model, List<Message> messages, Map<String, Object> responseFormat, int timeoutMs) {
    }

    record ChatResponse(String content, Integer promptTokens, Integer completionTokens) {
    }

    String name();

    ChatResponse chat(ChatRequest request);

    default boolean healthy() {
        return true;
    }
}
