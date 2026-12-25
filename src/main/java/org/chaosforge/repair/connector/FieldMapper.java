package org.chaosforge.repair.connector;

import org.yaml.snakeyaml.Yaml;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 变量 ⇄ 报文字段映射；缺必填映射项即阻止发请求并建 incident。 */
public final class FieldMapper {

    private static final Set<String> REQUIRED_WRITE = Set.of(
            "repair_no", "asset_code", "dept_code", "priority", "fault_card", "state");

    private final Map<String, Object> config;

    public FieldMapper(Path yamlFile) {
        try {
            Object loaded = new Yaml().load(Files.newInputStream(yamlFile));
            config = loaded instanceof Map<?, ?> map ? cast(map) : Map.of();
        } catch (Exception e) {
            throw new IllegalStateException("读字段映射失败 " + yamlFile + "：" + e.getMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> map) {
        Map<String, Object> out = new LinkedHashMap<>();
        map.forEach((k, v) -> out.put(String.valueOf(k), v));
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> endpoint(String key) {
        Object endpoints = config.get("endpoints");
        if (!(endpoints instanceof Map<?, ?> map) || !(map.get(key) instanceof Map<?, ?> endpoint)) {
            throw new IllegalArgumentException("字段映射缺少端点：" + key);
        }
        return cast(endpoint);
    }

    public String method(String endpointKey) {
        return String.valueOf(endpoint(endpointKey).getOrDefault("method", "GET"));
    }

    public String path(String endpointKey) {
        return String.valueOf(endpoint(endpointKey).get("path"));
    }

    /** 请求侧组装报文字段；缺项全部列出，不静默丢字段。 */
    public Map<String, Object> request(String endpointKey, Map<String, Object> variables) {
        Object raw = endpoint(endpointKey).get("request");
        if (!(raw instanceof Map<?, ?> mapping)) {
            return Map.of();
        }
        List<String> missing = new ArrayList<>();
        Map<String, Object> body = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : mapping.entrySet()) {
            String varName = String.valueOf(e.getKey());
            String fieldName = String.valueOf(e.getValue());
            if (!variables.containsKey(varName) || variables.get(varName) == null) {
                if (REQUIRED_WRITE.contains(fieldName)) {
                    missing.add(varName + " → " + fieldName);
                }
                continue;
            }
            body.put(fieldName, variables.get(varName));
        }
        if (!missing.isEmpty()) {
            throw new MappingException("映射缺字段：" + String.join("、", missing));
        }
        return body;
    }

    /** 响应侧按映射回填变量名 → 值。 */
    public Map<String, Object> response(String endpointKey, Map<String, Object> responseBody) {
        Object raw = endpoint(endpointKey).get("response");
        if (!(raw instanceof Map<?, ?> mapping)) {
            return Map.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        mapping.forEach((field, variable) -> {
            Object value = responseBody.get(String.valueOf(field));
            out.put(String.valueOf(variable), value);
        });
        return out;
    }

    public static final class MappingException extends RuntimeException {
        public MappingException(String message) {
            super(message);
        }
    }
}
