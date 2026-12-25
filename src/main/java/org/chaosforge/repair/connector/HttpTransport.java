package org.chaosforge.repair.connector;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;

/**
 * 全项目唯一的 HTTP 客户端出口。业务层（ledger / model / jobs）都通过本类发请求。
 */
public final class HttpTransport {

    public record Response(int status, String body, long latencyMs) {
        public boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    public static final class TransportException extends RuntimeException {
        private final String kind;

        public TransportException(String kind, String message, Throwable cause) {
            super(message, cause);
            this.kind = kind;
        }

        public TransportException(String kind, String message) {
            this(kind, message, null);
        }

        public String kind() {
            return kind;
        }
    }

    private final HttpClient client;

    public HttpTransport() {
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    public Response send(String method, String url, Map<String, String> headers, String body, Duration timeout) {
        long start = System.nanoTime();
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                    .timeout(timeout == null ? Duration.ofSeconds(20) : timeout);
            headers.forEach(builder::header);
            if ("GET".equalsIgnoreCase(method)) {
                builder.GET();
            } else {
                builder.method(method.toUpperCase(), HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
            }
            HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), response.body(),
                    Duration.ofNanos(System.nanoTime() - start).toMillis());
        } catch (HttpTimeoutException e) {
            throw new TransportException("READ_TIMEOUT", "请求超时：" + url, e);
        } catch (ConnectException e) {
            throw new TransportException("CONNECT_TIMEOUT", "连接失败：" + url, e);
        } catch (IOException e) {
            throw new TransportException("CONNECT_FAILED", "网络异常：" + url + " :: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TransportException("INTERRUPTED", "请求被中断：" + url, e);
        }
    }
}
