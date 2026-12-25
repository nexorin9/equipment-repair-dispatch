package org.chaosforge.repair.store;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 本地工作态存储（SQLite 单文件）。
 *
 * <p>权威数据源始终是院内资产台账；本地库只承载工作态：工单、节点事件、规范义务索引。
 * 建表语句幂等可重放；缺列等结构不兼容时显式报错，不静默跳过。
 */
public final class WorkStore implements AutoCloseable {

    /** 一条工单。 */
    public record RepairOrder(String repairNo, String reportedAt, String sourceFile, String assetHint,
                              String deviceCode, String deviceName, String tier, String symptomCode,
                              String symptomText, String priority, String state, String faultCardJson,
                              String basisDocNo, String basisClauseRef, String createdAt) {
    }

    /** 规范义务索引里的一行。 */
    public record BasisRow(String docNo, String sourceFile, String clauseRef, String duty, String scope,
                           String applies, Long deadlineMinutes, boolean signoffRequired, String reason) {
    }

    private final Connection conn;

    public WorkStore(Path dbFile) {
        try {
            Path parent = dbFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            this.conn = DriverManager.getConnection("jdbc:sqlite:" + dbFile.toString());
            this.conn.setAutoCommit(true);
            migrate();
        } catch (Exception e) {
            throw new IllegalStateException("无法打开本地工作态库 " + dbFile + "：" + e.getMessage(), e);
        }
    }

    private void migrate() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS schema_version (
                      version TEXT PRIMARY KEY,
                      applied_at TEXT NOT NULL
                    )""");
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS repair_orders (
                      repair_no TEXT PRIMARY KEY,
                      reported_at TEXT,
                      source_file TEXT,
                      asset_hint TEXT,
                      device_code TEXT,
                      device_name TEXT,
                      tier TEXT,
                      symptom_code TEXT,
                      symptom_text TEXT,
                      priority TEXT,
                      state TEXT,
                      fault_card_json TEXT,
                      basis_doc_no TEXT,
                      basis_clause_ref TEXT,
                      created_at TEXT NOT NULL
                    )""");
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS node_events (
                      id INTEGER PRIMARY KEY AUTOINCREMENT,
                      repair_no TEXT NOT NULL,
                      node TEXT NOT NULL,
                      actor TEXT,
                      action TEXT NOT NULL,
                      detail TEXT,
                      created_at TEXT NOT NULL
                    )""");
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS basis_index (
                      doc_no TEXT NOT NULL,
                      source_file TEXT NOT NULL,
                      clause_ref TEXT NOT NULL,
                      duty TEXT NOT NULL,
                      scope TEXT NOT NULL,
                      applies TEXT NOT NULL,
                      deadline_minutes INTEGER,
                      signoff_required INTEGER NOT NULL,
                      reason TEXT,
                      PRIMARY KEY (doc_no, source_file, clause_ref)
                    )""");
            st.executeUpdate("CREATE INDEX IF NOT EXISTS idx_node_events_repair ON node_events(repair_no)");
            st.executeUpdate("CREATE INDEX IF NOT EXISTS idx_basis_applies ON basis_index(applies)");
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT OR IGNORE INTO schema_version(version, applied_at) VALUES (?, ?)")) {
                ps.setString(1, "001_init");
                ps.setString(2, java.time.LocalDateTime.now().toString());
                ps.executeUpdate();
            }
        }
    }

    /** 工单幂等写入：同一 repair_no 重复投递不产生第二行。 */
    public boolean saveOrder(RepairOrder o) {
        String sql = """
                INSERT INTO repair_orders(repair_no, reported_at, source_file, asset_hint, device_code,
                  device_name, tier, symptom_code, symptom_text, priority, state, fault_card_json,
                  basis_doc_no, basis_clause_ref, created_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT(repair_no) DO UPDATE SET
                  priority=excluded.priority, state=excluded.state,
                  fault_card_json=excluded.fault_card_json, basis_doc_no=excluded.basis_doc_no,
                  basis_clause_ref=excluded.basis_clause_ref""";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, o.repairNo());
            ps.setString(2, o.reportedAt());
            ps.setString(3, o.sourceFile());
            ps.setString(4, o.assetHint());
            ps.setString(5, o.deviceCode());
            ps.setString(6, o.deviceName());
            ps.setString(7, o.tier());
            ps.setString(8, o.symptomCode());
            ps.setString(9, o.symptomText());
            ps.setString(10, o.priority());
            ps.setString(11, o.state());
            ps.setString(12, o.faultCardJson());
            ps.setString(13, o.basisDocNo());
            ps.setString(14, o.basisClauseRef());
            ps.setString(15, o.createdAt());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new IllegalStateException("写工单失败 " + o.repairNo() + "：" + e.getMessage(), e);
        }
    }

    public void appendEvent(String repairNo, String node, String actor, String action, String detail) {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO node_events(repair_no, node, actor, action, detail, created_at) VALUES (?,?,?,?,?,?)")) {
            ps.setString(1, repairNo);
            ps.setString(2, node);
            ps.setString(3, actor);
            ps.setString(4, action);
            ps.setString(5, detail);
            ps.setString(6, java.time.LocalDateTime.now().toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("写节点事件失败：" + e.getMessage(), e);
        }
    }

    /** 规范义务索引：幂等 upsert。 */
    public void saveBasisRow(BasisRow r) {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO basis_index(doc_no, source_file, clause_ref, duty, scope, applies,
                  deadline_minutes, signoff_required, reason)
                VALUES (?,?,?,?,?,?,?,?,?)
                ON CONFLICT(doc_no, source_file, clause_ref) DO UPDATE SET
                  duty=excluded.duty, scope=excluded.scope, applies=excluded.applies,
                  deadline_minutes=excluded.deadline_minutes,
                  signoff_required=excluded.signoff_required, reason=excluded.reason""")) {
            ps.setString(1, r.docNo());
            ps.setString(2, r.sourceFile());
            ps.setString(3, r.clauseRef());
            ps.setString(4, r.duty());
            ps.setString(5, r.scope());
            ps.setString(6, r.applies());
            if (r.deadlineMinutes() == null) {
                ps.setNull(7, java.sql.Types.INTEGER);
            } else {
                ps.setLong(7, r.deadlineMinutes());
            }
            ps.setInt(8, r.signoffRequired() ? 1 : 0);
            ps.setString(9, r.reason());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("写规范义务索引失败：" + e.getMessage(), e);
        }
    }

    /** 取「直接承接设备维保工单」的条款，作为工单检查项来源。 */
    public List<BasisRow> applicableChecks() {
        List<BasisRow> out = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT doc_no, source_file, clause_ref, duty, scope, applies, deadline_minutes,"
                             + " signoff_required, reason FROM basis_index WHERE applies='yes' ORDER BY doc_no, clause_ref")) {
            while (rs.next()) {
                out.add(new BasisRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6),
                        rs.getObject(7) == null ? null : rs.getLong(7),
                        rs.getInt(8) != 0, rs.getString(9)));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("读规范义务索引失败：" + e.getMessage(), e);
        }
        return out;
    }

    /** 取「需人工确认」的条款（人工确认点在工单上显式列出）。 */
    public List<BasisRow> manualChecks() {
        List<BasisRow> out = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT doc_no, source_file, clause_ref, duty, scope, applies, deadline_minutes,"
                             + " signoff_required, reason FROM basis_index WHERE applies='manual' ORDER BY doc_no, clause_ref")) {
            while (rs.next()) {
                out.add(new BasisRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6),
                        rs.getObject(7) == null ? null : rs.getLong(7),
                        rs.getInt(8) != 0, rs.getString(9)));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("读规范义务索引失败：" + e.getMessage(), e);
        }
        return out;
    }

    public Map<String, Integer> counts() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String table : new String[]{"repair_orders", "node_events", "basis_index"}) {
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
                rs.next();
                out.put(table, rs.getInt(1));
            } catch (SQLException e) {
                throw new IllegalStateException("统计失败：" + e.getMessage(), e);
            }
        }
        return out;
    }

    @Override
    public void close() {
        try {
            conn.close();
        } catch (SQLException ignored) {
            // 关闭失败不影响已完成写入
        }
    }
}
