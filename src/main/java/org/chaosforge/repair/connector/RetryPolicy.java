package org.chaosforge.repair.connector;

/** 指数退避重试策略：仅连接失败 / 超时 / 5xx / 429 重试，4xx 不重试。 */
public record RetryPolicy(int maxAttempts, long baseDelayMs, boolean retryOn429) {

    public RetryPolicy {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts 必须 ≥ 1");
        }
    }

    public static RetryPolicy defaults() {
        return new RetryPolicy(3, 100, true);
    }

    public boolean shouldRetryStatus(int status) {
        return status >= 500 || (status == 429 && retryOn429);
    }

    public boolean shouldRetryTransport(HttpTransport.TransportException e) {
        return switch (e.kind()) {
            case "READ_TIMEOUT", "CONNECT_TIMEOUT", "CONNECT_FAILED" -> true;
            default -> false;
        };
    }

    public long delayMs(int attempt) {
        return baseDelayMs * (1L << Math.max(0, attempt - 1));
    }

    public void sleep(int attempt) {
        if (attempt <= 0) {
            return;
        }
        try {
            Thread.sleep(delayMs(attempt));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
