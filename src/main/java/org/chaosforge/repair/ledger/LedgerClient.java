package org.chaosforge.repair.ledger;

import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 取数适配层 · 形态二：院内资产台账（正式接口形态）。
 *
 * <p>真实出站调用：
 * <ul>
 *   <li>读资产：{@code GET {EQUIPMENT_BASE_URL}/api/v1/equipment-assets}，请求头 {@code Authorization: Bearer $EQUIPMENT_TOKEN}；</li>
 *   <li>地址与令牌一律从环境变量读，代码里不出现任何真实地址与凭据；</li>
 *   <li>台账不可达时抛 {@link LedgerException}，由调用方显式降级（标注「资产未校验」），不静默当作已校验。</li>
 * </ul>
 */
public final class LedgerClient {

    /** 台账里的资产台账行。 */
    public record Asset(String assetCode, String assetName, String modelCode, String deptCode, String deptName,
                        String installSite, String warrantyExpireDate, String serviceContractNo, String status) {
    }

    /** 台账不可达 / 返回异常。 */
    public static final class LedgerException extends RuntimeException {
        public LedgerException(String message, Throwable cause) {
            super(message, cause);
        }

        public LedgerException(String message) {
            super(message);
        }
    }

    private final String baseUrl;
    private final String token;
    private final HttpClient http;

    public LedgerClient(String baseUrl, String token) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.token = token;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    /** 读资产台账；失败抛 {@link LedgerException}（调用方决定如何降级并显式标注）。 */
    @SuppressWarnings("unchecked")
    public List<Asset> listAssets() {
        URI uri = URI.create(baseUrl + "/api/v1/equipment-assets");
        HttpRequest.Builder req = HttpRequest.newBuilder(uri).GET().timeout(Duration.ofSeconds(10));
        if (token != null && !token.isBlank()) {
            req.header("Authorization", "Bearer " + token);
        }
        req.header("Accept", "application/json");
        HttpResponse<String> resp;
        try {
            resp = http.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new LedgerException("资产台账不可达：" + uri + "（" + e.getMessage() + "）", e);
        }
        if (resp.statusCode() / 100 != 2) {
            throw new LedgerException("资产台账返回 HTTP " + resp.statusCode() + "：" + truncate(resp.body()));
        }
        Object parsed;
        try {
            parsed = new Yaml().load(resp.body());
        } catch (RuntimeException e) {
            throw new LedgerException("资产台账响应不是可解析的 JSON：" + truncate(resp.body()), e);
        }
        List<Object> rows = extractRows(parsed);
        List<Asset> out = new ArrayList<>();
        for (Object row : rows) {
            if (row instanceof Map<?, ?> m) {
                out.add(new Asset(
                        s(m.get("asset_code")),
                        s(m.get("asset_name")),
                        s(m.get("model_code")),
                        s(m.get("dept_code")),
                        s(m.get("dept_name")),
                        s(m.get("install_site")),
                        s(m.get("warranty_expire_date")),
                        s(m.get("service_contract_no")),
                        s(m.get("status"))));
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<Object> extractRows(Object parsed) {
        if (parsed instanceof List<?> l) {
            return new ArrayList<>(l);
        }
        if (parsed instanceof Map<?, ?> m) {
            for (String key : new String[]{"items", "data", "records", "assets", "rows"}) {
                Object v = m.get(key);
                if (v instanceof List<?> l) {
                    return new ArrayList<>(l);
                }
            }
        }
        return List.of();
    }

    private static String s(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() <= 200 ? s : s.substring(0, 200) + "…";
    }
}
