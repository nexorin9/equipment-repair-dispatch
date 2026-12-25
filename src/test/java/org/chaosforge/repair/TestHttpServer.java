package org.chaosforge.repair;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

/** 测试层本地协议替身：只在 src/test/ 使用，产品代码不引用。 */
public final class TestHttpServer implements AutoCloseable {

    public record Recorded(String method, String path, String body, String authorization, String idempotencyKey) {
    }

    private final HttpServer server;
    private final List<Recorded> recorded = new ArrayList<>();

    public TestHttpServer(BiFunction<Recorded, Integer[], String> handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> respond(exchange, handler));
        server.start();
    }

    private void respond(HttpExchange exchange, BiFunction<Recorded, Integer[], String> handler) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Recorded r = new Recorded(exchange.getRequestMethod(), exchange.getRequestURI().toString(), body,
                exchange.getRequestHeaders().getFirst("Authorization"),
                exchange.getRequestHeaders().getFirst("Idempotency-Key"));
        recorded.add(r);
        Integer[] status = new Integer[]{200};
        String response = handler.apply(r, status);
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status[0], bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public List<Recorded> recorded() {
        return List.copyOf(recorded);
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
