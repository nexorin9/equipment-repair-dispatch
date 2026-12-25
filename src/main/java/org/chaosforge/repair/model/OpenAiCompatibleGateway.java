package org.chaosforge.repair.model;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.connector.Idempotency;
import org.chaosforge.repair.json.Json;
import org.chaosforge.repair.json.JsonParser;
import org.chaosforge.repair.store.Db;
import org.chaosforge.repair.store.ModelCallRepository;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 单一 ModelGateway 实现：OpenAI-compatible 协议 + schema 校验 + 重试/降级 + 审计。
 * 401/403 不重试；超时/5xx 最多重试 2 次；schema 校验失败重试 1 次；失败一律交上层转人工。
 */
public final class OpenAiCompatibleGateway implements ModelGateway {

    private final AppConfig config;
    private final ProviderRegistry registry;
    private final Db db;
    private final int maxRetries;
    private final String promptVersion;

    public OpenAiCompatibleGateway(AppConfig config, HttpTransport transport, Db db) {
        this(config, new ProviderRegistry().register(new OpenAiProvider(config, transport)), db);
    }

    public OpenAiCompatibleGateway(AppConfig config, ProviderRegistry registry, Db db) {
        this.config = config;
        this.registry = registry;
        this.db = db;
        this.maxRetries = config.yamlInt("model.maxRetries", 2);
        this.promptVersion = config.yamlText("model.promptVersion", "fault-card-v3");
    }

    @Override
    public boolean configured() {
        return config.has(AppConfig.MODEL_BASE_URL) && config.has(AppConfig.MODEL_API_KEY);
    }

    public ProviderRegistry registry() {
        return registry;
    }

    @Override
    public Outcome call(Request request) {
        String requestId = "MR-" + UUID.randomUUID().toString().substring(0, 12);
        long start = System.nanoTime();
        if (!configured()) {
            audit(request, requestId, "UNCONFIGURED", 0, null, "模型未配置", 0, 0, 0);
            return new Outcome(Status.UNCONFIGURED, Map.of(),
                    new Error("UNCONFIGURED", "模型未配置：MODEL_BASE_URL / MODEL_API_KEY 缺失"), 0, requestId);
        }
        String providerName = config.get("MODEL_PROVIDER", config.yamlText("model.provider", "openai-compatible"));
        Provider provider = registry.get(providerName);
        String prompt = buildPrompt(request);
        Map<String, Object> responseFormat = Map.of(
                "type", "json_schema",
                "json_schema", Map.of("name", request.type().name().toLowerCase(), "schema", request.schema()));
        Provider.ChatRequest chatRequest = new Provider.ChatRequest(
                config.get(AppConfig.MODEL_NAME, "hospital-assistant"),
                List.of(new Provider.Message("system", systemPrompt(request.type())),
                        new Provider.Message("user", prompt)),
                responseFormat,
                config.yamlInt("model.timeoutMs", 20000));

        int attempts = 0;
        String lastContent = null;
        Error lastError = null;
        while (attempts <= maxRetries) {
            attempts++;
            try {
                Provider.ChatResponse chat = provider.chat(chatRequest);
                lastContent = chat.content();
                Map<String, Object> data = JsonParser.object(lastContent);
                List<String> required = requiredOf(request.schema());
                List<String> missing = required.stream().filter(k -> !data.containsKey(k)).toList();
                if (!missing.isEmpty()) {
                    lastError = new Error("SCHEMA_INVALID", "结构化输出缺字段：" + missing);
                    if (attempts > 1) {
                        break;
                    }
                    continue;
                }
                audit(request, requestId, "OK:" + request.schema().getOrDefault("title", "schema"),
                        attempts, lastContent, null, chat.promptTokens(), chat.completionTokens(),
                        Duration.ofNanos(System.nanoTime() - start).toMillis());
                return new Outcome(Status.OK, data, null, attempts, requestId);
            } catch (HttpTransport.TransportException e) {
                String kind = e.kind();
                if ("AUTH".equals(kind)) {
                    lastError = new Error("AUTH", e.getMessage());
                    audit(request, requestId, "AUTH_ERROR", attempts, null, lastError.message(), null, null,
                            Duration.ofNanos(System.nanoTime() - start).toMillis());
                    return new Outcome(Status.AUTH_ERROR, Map.of(), lastError, attempts, requestId);
                }
                boolean retryable = "READ_TIMEOUT".equals(kind) || "CONNECT_TIMEOUT".equals(kind)
                        || "HTTP_5XX".equals(kind);
                lastError = new Error(kind, e.getMessage());
                if (!retryable || attempts > maxRetries) {
                    break;
                }
                try {
                    Thread.sleep(50L * attempts);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            } catch (RuntimeException e) {
                lastError = new Error("PARSE_ERROR", e.getMessage());
                if (attempts > 1) {
                    break;
                }
            }
        }
        audit(request, requestId, "DEGRADED_MANUAL", attempts, lastContent,
                lastError == null ? "降级" : lastError.message(), null, null,
                Duration.ofNanos(System.nanoTime() - start).toMillis());
        return new Outcome(Status.DEGRADED, Map.of(),
                lastError == null ? new Error("DEGRADED", "模型不可用") : lastError, attempts, requestId);
    }

    private void audit(Request request, String requestId, String validation, int attempts, String output,
                       String error, Integer inputTokens, Integer outputTokens, long latencyMs) {
        if (db == null) {
            return;
        }
        String debugExcerpt = null;
        if ("true".equalsIgnoreCase(config.get("MODEL_DEBUG"))) {
            debugExcerpt = mask(request.rawText());
        }
        db.modelCalls.save(new ModelCallRepository.Call(requestId, request.repairNo(),
                config.get("MODEL_PROVIDER", "openai-compatible"),
                config.get(AppConfig.MODEL_NAME, "hospital-assistant"), promptVersion,
                "字段 " + request.variables().keySet(), latencyMs,
                inputTokens, outputTokens,
                Idempotency.sha256((request.rawText() == null ? "" : request.rawText()) + request.variables()),
                output == null ? null : Idempotency.sha256(output), validation,
                validation.startsWith("DEGRADED"), error, attempts, debugExcerpt,
                java.time.LocalDateTime.now().toString()));
    }

    private static String buildPrompt(Request request) {
        Json.Obj obj = Json.obj().put("task", request.type().name()).put("raw_text", request.rawText());
        request.variables().forEach(obj::put);
        return obj.toString();
    }

    private static String systemPrompt(ModelGateway.CallType type) {
        return switch (type) {
            case EXTRACT -> "你是医学装备科故障卡抽取器。只输出 JSON，字段必须在 schema 内；证据跨度必须能在原文定位；表外枚举不要输出。";
            case TIMEOUT_REASON -> "你是工单超时原因归类器。只输出 JSON：category、evidence_quote、confidence；不确定时给低置信度。";
            case RETURN_ADVICE -> "你是验收退回建议器。只输出 JSON：action（返修/换机/转外委）、reason、evidence_quote、confidence。";
        };
    }

    @SuppressWarnings("unchecked")
    private static List<String> requiredOf(Map<String, Object> schema) {
        Object required = schema.get("required");
        if (required instanceof List<?> list) {
            List<String> out = new ArrayList<>();
            list.forEach(v -> out.add(String.valueOf(v)));
            return out;
        }
        return List.of();
    }

    private static String mask(String text) {
        if (text == null) {
            return null;
        }
        String shortText = text.length() > 120 ? text.substring(0, 120) : text;
        return shortText.replaceAll("\\d", "*");
    }
}
