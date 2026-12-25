package org.chaosforge.repair.store;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 待补写队列：失败请求带原幂等键与下次重试时间，可人工重投。 */
public final class PendingWritebackRepository {

    public record Item(String queueId, String repairNo, String endpoint, String method, String requestJson,
                       String idempotencyKey, String failureReason, int attempts, String nextRetryAt,
                       String state, String createdAt, String resolvedAt) {
    }

    private final Connection conn;

    public PendingWritebackRepository(Connection conn) {
        this.conn = conn;
    }

    public void enqueue(Item item) {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT OR REPLACE INTO pending_writeback(queue_id,repair_no,endpoint,method,request_json,
                  idempotency_key,failure_reason,attempts,next_retry_at,state,created_at,resolved_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)""")) {
            ps.setString(1, item.queueId());
            ps.setString(2, item.repairNo());
            ps.setString(3, item.endpoint());
            ps.setString(4, item.method());
            ps.setString(5, item.requestJson());
            ps.setString(6, item.idempotencyKey());
            ps.setString(7, item.failureReason());
            ps.setInt(8, item.attempts());
            ps.setString(9, item.nextRetryAt());
            ps.setString(10, item.state());
            ps.setString(11, item.createdAt());
            ps.setString(12, item.resolvedAt());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("待补写入队失败：" + e.getMessage(), e);
        }
    }

    public List<Item> listDue() {
        return query("SELECT * FROM pending_writeback WHERE state='PENDING' AND next_retry_at<=? ORDER BY next_retry_at",
                LocalDateTime.now().toString());
    }

    public List<Item> listAll() {
        return query("SELECT * FROM pending_writeback ORDER BY created_at");
    }

    /** 同一单据 + 幂等键只能有一条在途待补写，防止重放堆出重复人工待办。 */
    public Item findPending(String repairNo, String idempotencyKey) {
        List<Item> items = query("SELECT * FROM pending_writeback WHERE repair_no=? AND idempotency_key=? "
                + "AND state='PENDING' ORDER BY created_at LIMIT 1", repairNo, idempotencyKey);
        return items.isEmpty() ? null : items.get(0);
    }

    public void markSynced(String queueId) {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE pending_writeback SET state='SYNCED', resolved_at=? WHERE queue_id=?")) {
            ps.setString(1, LocalDateTime.now().toString());
            ps.setString(2, queueId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("标记重投成功失败：" + e.getMessage(), e);
        }
    }

    public int countPending() {
        try (var st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM pending_writeback WHERE state='PENDING'")) {
            rs.next();
            return rs.getInt(1);
        } catch (SQLException e) {
            throw new IllegalStateException("统计待补写队列失败：" + e.getMessage(), e);
        }
    }

    private List<Item> query(String sql, String... params) {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setString(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                List<Item> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new Item(rs.getString("queue_id"), rs.getString("repair_no"),
                            rs.getString("endpoint"), rs.getString("method"), rs.getString("request_json"),
                            rs.getString("idempotency_key"), rs.getString("failure_reason"),
                            rs.getInt("attempts"), rs.getString("next_retry_at"), rs.getString("state"),
                            rs.getString("created_at"), rs.getString("resolved_at")));
                }
                return out;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("读待补写队列失败：" + e.getMessage(), e);
        }
    }
}
