package org.chaosforge.repair.store;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SQLite 迁移执行器：幂等可重放；重复执行不报错，结构不兼容显式失败。
 */
public final class Migrator {

    private static final Map<String, Map<String, String>> REQUIRED_COLUMNS = requiredColumns();

    private final Connection conn;

    public Migrator(Connection conn) {
        this.conn = conn;
    }

    public static Migrator open(Path dbFile) {
        try {
            if (dbFile.getParent() != null) {
                Files.createDirectories(dbFile.getParent());
            }
            Connection c = DriverManager.getConnection("jdbc:sqlite:" + dbFile.toAbsolutePath());
            c.setAutoCommit(true);
            return new Migrator(c);
        } catch (Exception e) {
            throw new IllegalStateException("无法打开工作态库 " + dbFile + "：" + e.getMessage(), e);
        }
    }

    public Connection connection() {
        return conn;
    }

    /** 执行全部迁移脚本；重复执行安全。 */
    public void migrate(Path sqlFile) {
        String sql;
        try {
            sql = Files.readString(sqlFile);
        } catch (Exception e) {
            throw new IllegalStateException("读迁移脚本失败 " + sqlFile + "：" + e.getMessage(), e);
        }
        try (Statement st = conn.createStatement()) {
            for (String statement : split(sql)) {
                if (!statement.isBlank()) {
                    st.executeUpdate(statement);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("迁移脚本执行失败：" + e.getMessage(), e);
        }
        repairLegacyColumns();
        validate();
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT OR REPLACE INTO schema_version(version, applied_at) VALUES (?, ?)")) {
            ps.setString(1, "001_init");
            ps.setString(2, LocalDateTime.now().toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("记录 schema 版本失败：" + e.getMessage(), e);
        }
    }

    /** 校验 8 张核心表及关键列存在；缺列直接失败，不静默跳过。 */
    public void validate() {
        List<String> problems = new ArrayList<>();
        for (Map.Entry<String, Map<String, String>> table : REQUIRED_COLUMNS.entrySet()) {
            if (!tableExists(table.getKey())) {
                problems.add("缺表 " + table.getKey());
                continue;
            }
            for (String column : table.getValue().keySet()) {
                if (!columnExists(table.getKey(), column)) {
                    problems.add(table.getKey() + "." + column + " 缺失");
                }
            }
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("工作态库结构不兼容：" + String.join("；", problems));
        }
    }

    private boolean tableExists(String table) {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name=?")) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) > 0;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("检查表失败：" + e.getMessage(), e);
        }
    }

    private boolean columnExists(String table, String column) {
        try (PreparedStatement ps = conn.prepareStatement("PRAGMA table_info(" + table + ")");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                if (column.equalsIgnoreCase(rs.getString("name"))) {
                    return true;
                }
            }
            return false;
        } catch (SQLException e) {
            throw new IllegalStateException("检查列失败：" + e.getMessage(), e);
        }
    }

    /** 老版本 repair_orders 只有 15 列；补齐新列而不改原有事实。 */
    private void repairLegacyColumns() {
        if (!tableExists("repair_orders")) {
            return;
        }
        Map<String, String> defaults = Map.ofEntries(
                Map.entry("asset_code", "TEXT"),
                Map.entry("dept_code", "TEXT"),
                Map.entry("dept_name", "TEXT"),
                Map.entry("assigned_engineer", "TEXT"),
                Map.entry("disposal_note", "TEXT"),
                Map.entry("closed_at", "TEXT"),
                Map.entry("sync_state", "TEXT DEFAULT 'LOCAL'"),
                Map.entry("receipt_no", "TEXT"),
                Map.entry("accepted_state", "TEXT"),
                Map.entry("spec_version", "TEXT"),
                Map.entry("pending_reason", "TEXT"));
        try (Statement st = conn.createStatement()) {
            for (Map.Entry<String, String> e : defaults.entrySet()) {
                if (!columnExists("repair_orders", e.getKey())) {
                    st.executeUpdate("ALTER TABLE repair_orders ADD COLUMN " + e.getKey() + " " + e.getValue());
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("补齐旧表列失败：" + e.getMessage(), e);
        }
    }

    private static List<String> split(String sql) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : sql.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("--") || trimmed.isEmpty()) {
                continue;
            }
            current.append(line).append('\n');
            if (trimmed.endsWith(";")) {
                out.add(current.toString().trim());
                current.setLength(0);
            }
        }
        if (!current.isEmpty()) {
            out.add(current.toString().trim());
        }
        return out;
    }

    private static Map<String, Map<String, String>> requiredColumns() {
        Map<String, Map<String, String>> m = new LinkedHashMap<>();
        m.put("schema_version", Map.of("version", "TEXT", "applied_at", "TEXT"));
        m.put("repair_orders", Map.of("repair_no", "TEXT", "state", "TEXT", "fault_card_json", "TEXT"));
        m.put("process_instances", Map.of("process_instance_id", "TEXT", "business_key", "TEXT", "spec_version", "TEXT"));
        m.put("activity_instances", Map.of("activity_instance_id", "TEXT", "process_instance_id", "TEXT", "node_key", "TEXT"));
        m.put("incidents", Map.of("incident_id", "TEXT", "repair_no", "TEXT", "type", "TEXT", "state", "TEXT"));
        m.put("node_events", Map.of("repair_no", "TEXT", "action", "TEXT", "created_at", "TEXT"));
        m.put("outbound_calls", Map.of("call_id", "TEXT", "endpoint", "TEXT", "result", "TEXT"));
        m.put("model_calls", Map.of("request_id", "TEXT", "input_hash", "TEXT"));
        m.put("pending_writeback", Map.of("queue_id", "TEXT", "idempotency_key", "TEXT", "next_retry_at", "TEXT"));
        return m;
    }
}
