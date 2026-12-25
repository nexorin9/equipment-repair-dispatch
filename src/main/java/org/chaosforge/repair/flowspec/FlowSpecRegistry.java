package org.chaosforge.repair.flowspec;

import org.chaosforge.repair.store.Db;
import org.yaml.snakeyaml.Yaml;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.PreparedStatement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** 流程规格注册表 + 热加载 + 生效期切换；在途实例版本不被新版本改写。 */
public final class FlowSpecRegistry {

    public static final Set<String> DEFAULT_CONNECTORS = Set.of(
            "equipment-ledger-read", "equipment-ledger-write", "wecom-webhook",
            "ledgerRead", "ledgerWrite", "wecomNotify");

    private final Path specFile;
    private final Path decisionsFile;
    private final Db db;
    private final FlowSpecValidator validator = new FlowSpecValidator();
    private final List<FlowSpec> registered = new ArrayList<>();
    private Consumer<String> invalidHandler = reason -> { };
    private FlowSpec current;
    private String fileHash = "";

    public FlowSpecRegistry(Path specFile, Path decisionsFile, Db db) {
        this.specFile = specFile;
        this.decisionsFile = decisionsFile;
        this.db = db;
    }

    public FlowSpecRegistry onInvalid(Consumer<String> handler) {
        this.invalidHandler = handler;
        return this;
    }

    /** 启动时加载；校验失败一次性抛出全部错误，不逐个报、不静默跳过。 */
    public FlowSpec load() {
        FlowSpec spec = parse(specFile);
        List<String> errors = validator.validate(spec, decisionKeys(), DEFAULT_CONNECTORS);
        if (!errors.isEmpty()) {
            throw new SpecValidationException(errors);
        }
        current = spec;
        registered.clear();
        registered.add(spec);
        register(spec, "ACTIVE");
        fileHash = hash(specFile);
        return spec;
    }

    /** 文件变更检测 → 重新校验 → 成功注册新版本，失败保留旧版本。 */
    public boolean reloadIfChanged() {
        String newHash = hash(specFile);
        if (newHash.equals(fileHash)) {
            return false;
        }
        try {
            FlowSpec candidate = parse(specFile);
            List<String> errors = validator.validate(candidate, decisionKeys(), DEFAULT_CONNECTORS);
            if (!errors.isEmpty()) {
                throw new SpecValidationException(errors);
            }
            registered.stream().filter(s -> s.version().equals(candidate.version()))
                    .forEach(s -> register(s, "REPLACED"));
            current = candidate;
            registered.add(candidate);
            register(candidate, "ACTIVE");
            fileHash = newHash;
            return true;
        } catch (RuntimeException e) {
            String reason = e.getMessage();
            invalidHandler.accept(reason);
            return false;
        }
    }

    public FlowSpec current() {
        return current;
    }

    public List<FlowSpec> registered() {
        return List.copyOf(registered);
    }

    public String currentVersion() {
        return current == null ? "1.0.0" : current.version();
    }

    public FlowSpec effectiveOn(LocalDate date) {
        for (int i = registered.size() - 1; i >= 0; i--) {
            if (registered.get(i).effectiveOn(date)) {
                return registered.get(i);
            }
        }
        throw new IllegalStateException("没有在生效期内的流程规格：" + date);
    }

    private Set<String> decisionKeys() {
        try {
            Object loaded = new Yaml().load(Files.newInputStream(decisionsFile));
            if (!(loaded instanceof Map<?, ?> map) || !(map.get("tables") instanceof Map<?, ?> tables)) {
                return Set.of();
            }
            return new LinkedHashSet<>(tables.keySet().stream().map(String::valueOf).toList());
        } catch (Exception e) {
            throw new IllegalStateException("读决策键失败 " + decisionsFile + "：" + e.getMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
    private FlowSpec parse(Path file) {
        try {
            Object loaded = new Yaml().load(Files.newInputStream(file));
            Map<String, Object> root = (Map<String, Object>) loaded;
            String version = String.valueOf(root.getOrDefault("version", ""));
            LocalDate from = date(root.get("effectiveFrom"));
            LocalDate to = date(root.get("effectiveTo"));
            Set<String> keys = new LinkedHashSet<>();
            Object keyList = root.get("decisionKeys");
            if (keyList instanceof List<?> list) {
                list.forEach(k -> keys.add(String.valueOf(k)));
            }
            Set<String> connectors = new LinkedHashSet<>();
            if (root.get("connectors") instanceof Map<?, ?> map) {
                map.values().forEach(v -> connectors.add(String.valueOf(v)));
            }
            Map<String, FlowSpec.Node> nodes = new LinkedHashMap<>();
            List<String> order = new ArrayList<>();
            if (root.get("nodes") instanceof List<?> list) {
                for (Object item : list) {
                    Map<String, Object> n = (Map<String, Object>) item;
                    String key = String.valueOf(n.get("nodeKey"));
                    order.add(key);
                    nodes.put(key, new FlowSpec.Node(key,
                            String.valueOf(n.getOrDefault("name", key)),
                            String.valueOf(n.getOrDefault("type", "human")),
                            Integer.parseInt(String.valueOf(n.getOrDefault("timeoutMinutes", 0))),
                            text(n.get("decisionKey")),
                            text(n.get("connector")),
                            text(n.get("next"))));
                }
            }
            return new FlowSpec(version, from, to, keys, connectors, nodes, order);
        } catch (Exception e) {
            throw new IllegalStateException("解析流程规格失败 " + file + "：" + e.getMessage(), e);
        }
    }

    private static String text(Object value) {
        return value == null || "null".equalsIgnoreCase(String.valueOf(value)) ? null : String.valueOf(value);
    }

    private static LocalDate date(Object value) {
        if (value instanceof LocalDate localDate) {
            return localDate;
        }
        if (value instanceof java.util.Date date) {
            return date.toInstant().atZone(java.time.ZoneOffset.UTC).toLocalDate();
        }
        String s = text(value);
        return s == null ? null : LocalDate.parse(s);
    }

    private void register(FlowSpec spec, String status) {
        if (db == null) {
            return;
        }
        try (PreparedStatement ps = db.connection().prepareStatement("""
                INSERT OR REPLACE INTO spec_versions(version,effective_from,effective_to,node_count,status,detail,registered_at)
                VALUES (?,?,?,?,?,?,?)""")) {
            ps.setString(1, spec.version());
            ps.setString(2, String.valueOf(spec.effectiveFrom()));
            ps.setString(3, String.valueOf(spec.effectiveTo()));
            ps.setInt(4, spec.nodes().size());
            ps.setString(5, status);
            ps.setString(6, "决策键 " + spec.decisionKeys() + "；连接器 " + spec.connectors());
            ps.setString(7, java.time.LocalDateTime.now().toString());
            ps.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException("登记规格版本失败：" + e.getMessage(), e);
        }
    }

    private static String hash(Path file) {
        try {
            byte[] bytes = Files.readAllBytes(file);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("计算规格文件哈希失败：" + e.getMessage(), e);
        }
    }

    public static final class SpecValidationException extends RuntimeException {
        private final List<String> errors;

        public SpecValidationException(List<String> errors) {
            super("流程规格校验失败（共 " + errors.size() + " 项）：\n- " + String.join("\n- ", errors));
            this.errors = List.copyOf(errors);
        }

        public List<String> errors() {
            return errors;
        }
    }
}
