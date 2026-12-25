package org.chaosforge.repair.store;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** 外呼审计 repository：默认只落请求摘要，不落原文。 */
public final class OutboundCallRepository {

    public record Call(String callId, String repairNo, String endpoint, String method, String idempotencyKey,
                       String requestSummary, Integer statusCode, long latencyMs, int attempts,
                       String result, String reason, String createdAt) {
    }

    private final Connection conn;

    public OutboundCallRepository(Connection conn) {
        this.conn = conn;
    }

    public void save(Call c) {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT OR REPLACE INTO outbound_calls(call_id,repair_no,endpoint,method,idempotency_key,
                  request_summary,status_code,latency_ms,attempts,result,reason,created_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)""")) {
            ps.setString(1, c.callId());
            ps.setString(2, c.repairNo());
            ps.setString(3, c.endpoint());
            ps.setString(4, c.method());
            ps.setString(5, c.idempotencyKey());
            ps.setString(6, c.requestSummary());
            if (c.statusCode() == null) {
                ps.setNull(7, java.sql.Types.INTEGER);
            } else {
                ps.setInt(7, c.statusCode());
            }
            ps.setLong(8, c.latencyMs());
            ps.setInt(9, c.attempts());
            ps.setString(10, c.result());
            ps.setString(11, c.reason());
            ps.setString(12, c.createdAt());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("写出呼审计失败：" + e.getMessage(), e);
        }
    }

    public List<Call> list(String repairNo) {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM outbound_calls WHERE repair_no=? ORDER BY created_at")) {
            ps.setString(1, repairNo);
            try (ResultSet rs = ps.executeQuery()) {
                return readAll(rs);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("读外呼审计失败：" + e.getMessage(), e);
        }
    }

    public List<Call> listAll() {
        try (var st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM outbound_calls ORDER BY created_at")) {
            return readAll(rs);
        } catch (SQLException e) {
            throw new IllegalStateException("读外呼审计失败：" + e.getMessage(), e);
        }
    }

    private List<Call> readAll(ResultSet rs) throws SQLException {
        List<Call> out = new ArrayList<>();
        while (rs.next()) {
            out.add(new Call(rs.getString("call_id"), rs.getString("repair_no"), rs.getString("endpoint"),
                    rs.getString("method"), rs.getString("idempotency_key"), rs.getString("request_summary"),
                    (Integer) rs.getObject("status_code"), rs.getLong("latency_ms"), rs.getInt("attempts"),
                    rs.getString("result"), rs.getString("reason"), rs.getString("created_at")));
        }
        return out;
    }
}
