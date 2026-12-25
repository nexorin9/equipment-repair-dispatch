package org.chaosforge.repair.store;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 作业执行记录：同一 job_key + repair_no + period 唯一，保证幂等触发。 */
public final class JobRunRepository {

    public record Run(String runId, String jobKey, String repairNo, String period, String status,
                      String detail, String createdAt) {
    }

    private final Connection conn;

    public JobRunRepository(Connection conn) {
        this.conn = conn;
    }

    /** 返回 true 表示本周期首次领取；false 表示已执行过，调用方必须跳过。 */
    public boolean claim(String jobKey, String repairNo, String period) {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT OR IGNORE INTO job_runs(run_id,job_key,repair_no,period,status,detail,created_at)
                VALUES (?,?,?,?,?,?,?)""")) {
            ps.setString(1, UUID.randomUUID().toString());
            ps.setString(2, jobKey);
            ps.setString(3, repairNo);
            ps.setString(4, period);
            ps.setString(5, "RUNNING");
            ps.setString(6, "");
            ps.setString(7, LocalDateTime.now().toString());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new IllegalStateException("领取作业周期失败：" + e.getMessage(), e);
        }
    }

    public void finish(String jobKey, String repairNo, String period, String status, String detail) {
        try (PreparedStatement ps = conn.prepareStatement("""
                UPDATE job_runs SET status=?, detail=? WHERE job_key=? AND repair_no=? AND period=?""")) {
            ps.setString(1, status);
            ps.setString(2, detail);
            ps.setString(3, jobKey);
            ps.setString(4, repairNo);
            ps.setString(5, period);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("记录作业结果失败：" + e.getMessage(), e);
        }
    }

    public int count(String jobKey, String repairNo, String period) {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT COUNT(*) FROM job_runs WHERE job_key=? AND repair_no=? AND period=?""")) {
            ps.setString(1, jobKey);
            ps.setString(2, repairNo);
            ps.setString(3, period);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("统计作业次数失败：" + e.getMessage(), e);
        }
    }

    public List<Run> listAll() {
        try (var st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM job_runs ORDER BY created_at")) {
            List<Run> out = new ArrayList<>();
            while (rs.next()) {
                out.add(new Run(rs.getString("run_id"), rs.getString("job_key"), rs.getString("repair_no"),
                        rs.getString("period"), rs.getString("status"), rs.getString("detail"),
                        rs.getString("created_at")));
            }
            return out;
        } catch (SQLException e) {
            throw new IllegalStateException("读作业记录失败：" + e.getMessage(), e);
        }
    }
}
