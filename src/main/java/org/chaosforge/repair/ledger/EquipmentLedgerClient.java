package org.chaosforge.repair.ledger;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.FieldMapper;
import org.chaosforge.repair.connector.HttpOutboundConnector;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.connector.Idempotency;
import org.chaosforge.repair.connector.OutboundConnector;
import org.chaosforge.repair.connector.RetryPolicy;
import org.chaosforge.repair.domain.Asset;
import org.chaosforge.repair.domain.RepairOrder;
import org.chaosforge.repair.json.Json;
import org.chaosforge.repair.json.JsonParser;
import org.chaosforge.repair.store.Db;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 资产台账真实出站客户端：读资产 / 写工单 / 读状态；凭据只从环境变量读。 */
public final class EquipmentLedgerClient {

    public record WriteResult(String receiptNo, String acceptedState, String idempotencyKey, String body) {
    }

    public static final class LedgerException extends RuntimeException {
        private final String result;

        public LedgerException(String result, String message) {
            super(message);
            this.result = result;
        }

        public String result() {
            return result;
        }
    }

    private final String baseUrl;
    private final String token;
    private final FieldMapper mapper;
    private final OutboundConnector readConnector;
    private final OutboundConnector writeConnector;

    public EquipmentLedgerClient(AppConfig config, HttpTransport transport, RetryPolicy retry,
                                 FieldMapper mapper, Db db) {
        this.baseUrl = stripTrailingSlash(config.get(AppConfig.EQUIPMENT_BASE_URL));
        this.token = config.get(AppConfig.EQUIPMENT_TOKEN);
        this.mapper = mapper;
        this.readConnector = new HttpOutboundConnector("equipment-ledger-read", transport, retry, db);
        this.writeConnector = new HttpOutboundConnector("equipment-ledger-write", transport, retry, db);
    }

    /** GET /api/v1/equipment-assets；请求失败抛错，绝不把失败当成「无资产」。 */
    public List<Asset> listAssets(String query) {
        requireConfigured();
        String url = baseUrl + mapper.path("listAssets") + "?q=" + URLEncoder.encode(query == null ? "" : query,
                StandardCharsets.UTF_8);
        OutboundConnector.Response response = readConnector.execute(new OutboundConnector.Request(
                "listAssets", url, "GET", authHeaders(), "", null, null));
        if (!response.ok()) {
            throw new LedgerException(response.result(),
                    "资产台账读取失败（" + response.result() + "）：" + response.reason());
        }
        Object parsed = JsonParser.parse(response.body());
        List<Object> rows = new ArrayList<>();
        if (parsed instanceof List<?> list) {
            rows.addAll(list);
        } else if (parsed instanceof Map<?, ?> map && map.get("items") instanceof List<?> list) {
            rows.addAll(list);
        }
        List<Asset> out = new ArrayList<>();
        for (Object row : rows) {
            if (row instanceof Map<?, ?> item) {
                out.add(toAsset(item));
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public Map<String, String> readRepairOrders(String from, String to) {
        requireConfigured();
        String url = baseUrl + mapper.path("readRepairOrders") + "?from=" + from + "&to=" + to;
        OutboundConnector.Response response = readConnector.execute(new OutboundConnector.Request(
                "readRepairOrders", url, "GET", authHeaders(), "", null, null));
        if (!response.ok()) {
            throw new LedgerException(response.result(), "台账工单状态读取失败：" + response.reason());
        }
        Map<String, String> states = new LinkedHashMap<>();
        Object parsed = JsonParser.parse(response.body());
        List<Object> rows = new ArrayList<>();
        if (parsed instanceof List<?> list) {
            rows.addAll(list);
        } else if (parsed instanceof Map<?, ?> map && map.get("items") instanceof List<?> items) {
            rows.addAll(items);
        }
        for (Object row : rows) {
            if (row instanceof Map<?, ?> item) {
                String no = String.valueOf(item.get("repair_no"));
                states.put(no, String.valueOf(item.get("state")));
            }
        }
        return states;
    }

    /** POST /api/v1/repair-orders；body 按 field-mapping.yaml 组装，幂等键恒定。 */
    public OutboundConnector.Request buildWriteRequest(String repairNo, String assetCode, String reportedAt,
                                                       Map<String, Object> variables) {
        requireConfigured();
        Map<String, Object> vars = new LinkedHashMap<>(variables);
        vars.putIfAbsent("repair_no", repairNo);
        vars.putIfAbsent("asset_code", assetCode);
        Json.Obj bodyObj = Json.obj();
        mapper.request("writeRepairOrder", vars).forEach(bodyObj::put);
        String key = Idempotency.key(assetCode, reportedAt);
        return new OutboundConnector.Request("writeRepairOrder",
                baseUrl + mapper.path("writeRepairOrder"), "POST", authHeadersWith(key),
                bodyObj.toString(), repairNo, key);
    }

    public WriteResult writeRepairOrder(String repairNo, String assetCode, String reportedAt,
                                        Map<String, Object> variables) {
        OutboundConnector.Request request = buildWriteRequest(repairNo, assetCode, reportedAt, variables);
        OutboundConnector.Response response = writeConnector.execute(request);
        if (!response.ok()) {
            throw new LedgerException(response.result(),
                    "工单回写失败（" + response.result() + "，幂等键 " + request.idempotencyKey() + "）："
                            + response.reason());
        }
        Map<String, Object> parsed = JsonParser.object(response.body());
        Map<String, Object> filled = mapper.response("writeRepairOrder", parsed);
        return new WriteResult(String.valueOf(filled.get("receipt_no")),
                String.valueOf(filled.get("accepted_state")), request.idempotencyKey(), response.body());
    }

    public Map<String, Object> buildWriteVariables(RepairOrder order, String faultCardJson) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("repair_no", order.repairNo());
        vars.put("asset_code", order.assetCode());
        vars.put("dept_code", order.deptCode());
        vars.put("priority", order.priority());
        vars.put("fault_card", faultCardJson);
        vars.put("assigned_engineer", order.assignedEngineer());
        vars.put("state", order.state().apiValue());
        vars.put("disposal_note", order.disposalNote());
        vars.put("closed_at", order.closedAt());
        return vars;
    }

    private void requireConfigured() {
        if (baseUrl == null || token == null) {
            throw new LedgerException("UNCONFIGURED",
                    "资产台账未配置：请设置 EQUIPMENT_BASE_URL 与 EQUIPMENT_TOKEN（凭据只从环境变量读）");
        }
    }

    private Map<String, String> authHeaders() {
        return Map.of("Authorization", "Bearer " + token);
    }

    private Map<String, String> authHeadersWith(String idempotencyKey) {
        Map<String, String> headers = new LinkedHashMap<>(authHeaders());
        headers.put("Content-Type", "application/json");
        headers.put("Idempotency-Key", idempotencyKey);
        return headers;
    }

    private static Asset toAsset(Map<?, ?> item) {
        return new Asset(str(item.get("asset_code")), str(item.get("asset_name")), str(item.get("model_code")),
                str(item.get("dept_code")), str(item.get("dept_name")), str(item.get("install_site")),
                str(item.get("warranty_expire_date")), str(item.get("service_contract_no")), str(item.get("status")));
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String stripTrailingSlash(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
