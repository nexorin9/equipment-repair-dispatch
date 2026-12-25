package org.chaosforge.repair.connector;

import java.util.Map;

/** 出站连接器接口：execute(request) → response，含幂等键、退避策略与审计回调。 */
public interface OutboundConnector {

    record Request(String endpointKey, String url, String method, Map<String, String> headers,
                   String body, String repairNo, String idempotencyKey) {
    }

    record Response(int status, String body, int attempts, long latencyMs, String result, String reason) {
        public boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    Response execute(Request request);

    String name();
}
