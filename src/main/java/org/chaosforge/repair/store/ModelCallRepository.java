package org.chaosforge.repair.store;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** 模型调用审计 repository：默认只落 hash 与摘要。 */
public final class ModelCallRepository {

    public record Call(String requestId, String repairNo, String provider, String model, String promptVersion,
                       String paramsSummary, long latencyMs, Integer inputTokens, Integer outputTokens,
                       String inputHash, String outputHash, String validationResult, boolean degraded,
                       String errorKind, int attempts, String debugExcerpt, String createdAt) {
    }

    private final Connection conn;

    public ModelCallRepository(Connection conn) {
        this.conn = conn;
    }

    public void save(Call c) {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT OR REPLACE INTO model_calls(request_id,repair_no,provider,model,prompt_version,
                  params_summary,latency_ms,input_tokens,output_tokens,input_hash,output_hash,
                  validation_result,degraded,error_kind,attempts,debug_excerpt,created_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""")) {
            ps.setString(1, c.requestId());
            ps.setString(2, c.repairNo());
            ps.setString(3, c.provider());
            ps.setString(4, c.model());
            ps.setString(5, c.promptVersion());
            ps.setString(6, c.paramsSummary());
            ps.setLong(7, c.latencyMs());
            if (c.inputTokens() == null) {
                ps.setNull(8, java.sql.Types.INTEGER);
            } else {
                ps.setInt(8, c.inputTokens());
            }
            if (c.outputTokens() == null) {
                ps.setNull(9, java.sql.Types.INTEGER);
            } else {
                ps.setInt(9, c.outputTokens());
            }
            ps.setString(10, c.inputHash());
            ps.setString(11, c.outputHash());
            ps.setString(12, c.validationResult());
            ps.setInt(13, c.degraded() ? 1 : 0);
            ps.setString(14, c.errorKind());
            ps.setInt(15, c.attempts());
            ps.setString(16, c.debugExcerpt());
            ps.setString(17, c.createdAt());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("写模型调用审计失败：" + e.getMessage(), e);
        }
    }

    public List<Call> list(String repairNo) {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM model_calls WHERE repair_no=? ORDER BY created_at")) {
            ps.setString(1, repairNo);
            try (ResultSet rs = ps.executeQuery()) {
                return readAll(rs);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("读模型调用审计失败：" + e.getMessage(), e);
        }
    }

    private List<Call> readAll(ResultSet rs) throws SQLException {
        List<Call> out = new ArrayList<>();
        while (rs.next()) {
            out.add(new Call(rs.getString("request_id"), rs.getString("repair_no"), rs.getString("provider"),
                    rs.getString("model"), rs.getString("prompt_version"), rs.getString("params_summary"),
                    rs.getLong("latency_ms"), (Integer) rs.getObject("input_tokens"),
                    (Integer) rs.getObject("output_tokens"), rs.getString("input_hash"),
                    rs.getString("output_hash"), rs.getString("validation_result"),
                    rs.getInt("degraded") != 0, rs.getString("error_kind"), rs.getInt("attempts"),
                    rs.getString("debug_excerpt"), rs.getString("created_at")));
        }
        return out;
    }
}
