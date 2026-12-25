package org.chaosforge.repair.connector;

import org.chaosforge.repair.json.JsonParser;
import org.chaosforge.repair.store.Db;
import org.chaosforge.repair.store.OutboundCallRepository;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** 真实出站连接器：JDK HttpClient + 幂等键 + 指数退避 + 审计（审计失败不影响主流程）。 */
public final class HttpOutboundConnector implements OutboundConnector {

    private final String name;
    private final HttpTransport transport;
    private final RetryPolicy policy;
    private final Db db;
    private final Duration timeout;
    private int auditFailures;

    public HttpOutboundConnector(String name, HttpTransport transport, RetryPolicy policy, Db db) {
        this(name, transport, policy, db, Duration.ofSeconds(20));
    }

    public HttpOutboundConnector(String name, HttpTransport transport, RetryPolicy policy, Db db, Duration timeout) {
        this.name = name;
        this.transport = transport;
        this.policy = policy;
        this.db = db;
        this.timeout = timeout;
    }

    @Override
    public String name() {
        return name;
    }

    public int auditFailures() {
        return auditFailures;
    }

    @Override
    public Response execute(Request request) {
        int attempts = 0;
        long totalLatency = 0;
        String lastReason = "";
        int status = 0;
        String body = "";
        String result = "QUEUED";
        while (attempts < policy.maxAttempts()) {
            attempts++;
            try {
                HttpTransport.Response r = transport.send(request.method(), request.url(), request.headers(),
                        request.body(), timeout);
                status = r.status();
                body = r.body();
                totalLatency += r.latencyMs();
                if (r.ok()) {
                    result = "SUCCESS";
                    lastReason = "";
                    break;
                }
                lastReason = "HTTP " + status;
                if (!policy.shouldRetryStatus(status) || attempts >= policy.maxAttempts()) {
                    result = status == 429 || status >= 500 ? "QUEUED" : "FAILED";
                    break;
                }
            } catch (HttpTransport.TransportException e) {
                lastReason = e.kind() + " :: " + e.getMessage();
                if (!policy.shouldRetryTransport(e) || attempts >= policy.maxAttempts()) {
                    result = "QUEUED";
                    break;
                }
            }
            policy.sleep(attempts);
        }
        Response response = new Response(status, body, attempts, totalLatency, result, lastReason);
        audit(request, response);
        return response;
    }

    private void audit(Request request, Response response) {
        if (db == null) {
            return;
        }
        try {
            db.outbound.save(new OutboundCallRepository.Call(
                    UUID.randomUUID().toString(), request.repairNo(), request.url(), request.method(),
                    request.idempotencyKey(), summary(request.body()),
                    response.status() == 0 ? null : response.status(), response.latencyMs(), response.attempts(),
                    response.result(), response.reason(), java.time.LocalDateTime.now().toString()));
        } catch (RuntimeException e) {
            auditFailures++;
        }
    }

    /** 只落字段名与长度，不落原文。 */
    static String summary(String body) {
        if (body == null || body.isBlank()) {
            return "{}";
        }
        try {
            Map<String, Object> map = JsonParser.object(body);
            Map<String, Integer> lengths = new LinkedHashMap<>();
            map.forEach((k, v) -> lengths.put(k, String.valueOf(v).length()));
            return lengths.toString();
        } catch (RuntimeException e) {
            return "{unparsed_length=" + body.length() + "}";
        }
    }
}
