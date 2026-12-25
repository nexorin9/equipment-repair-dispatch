package org.chaosforge.repair.connector;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** 幂等键与通用哈希：sha256(asset_code|reported_at)，与时间、线程、重试次数无关。 */
public final class Idempotency {

    private Idempotency() {
    }

    public static String key(String assetCode, String reportedAt) {
        return sha256((assetCode == null ? "" : assetCode) + "|" + (reportedAt == null ? "" : reportedAt));
    }

    public static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("计算 SHA-256 失败：" + e.getMessage(), e);
        }
    }
}
