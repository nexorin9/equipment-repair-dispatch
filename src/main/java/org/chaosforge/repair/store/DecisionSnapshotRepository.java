package org.chaosforge.repair.store;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 决策快照：保存输入、命中链与结论，支持同输入回放比对。 */
public final class DecisionSnapshotRepository {

    public record Snapshot(String id, String repairNo, String decisionKey, String inputsJson,
                           String chainJson, String resultJson, String createdAt) {
    }

    private final Connection conn;

    public DecisionSnapshotRepository(Connection conn) {
        this.conn = conn;
    }

    public void save(String id, String repairNo, String key, String inputs, String chain, String result) {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT OR REPLACE INTO decision_snapshots(snapshot_id,repair_no,decision_key,
                  inputs_json,chain_json,result_json,created_at) VALUES (?,?,?,?,?,?,?)""")) {
            ps.setString(1, id);
            ps.setString(2, repairNo);
            ps.setString(3, key);
            ps.setString(4, inputs);
            ps.setString(5, chain);
            ps.setString(6, result);
            ps.setString(7, LocalDateTime.now().toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("写决策快照失败：" + e.getMessage(), e);
        }
    }

    public List<Snapshot> listAll() {
        try (var st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM decision_snapshots ORDER BY created_at")) {
            return readAll(rs);
        } catch (SQLException e) {
            throw new IllegalStateException("读全部决策快照失败：" + e.getMessage(), e);
        }
    }

    public List<Snapshot> list(String repairNo) {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM decision_snapshots WHERE repair_no=? ORDER BY created_at")) {
            ps.setString(1, repairNo);
            try (ResultSet rs = ps.executeQuery()) {
                return readAll(rs);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("读决策快照失败：" + e.getMessage(), e);
        }
    }

    private List<Snapshot> readAll(ResultSet rs) throws SQLException {
        List<Snapshot> out = new ArrayList<>();
        while (rs.next()) {
            out.add(new Snapshot(rs.getString("snapshot_id"), rs.getString("repair_no"),
                    rs.getString("decision_key"), rs.getString("inputs_json"),
                    rs.getString("chain_json"), rs.getString("result_json"), rs.getString("created_at")));
        }
        return out;
    }
}
