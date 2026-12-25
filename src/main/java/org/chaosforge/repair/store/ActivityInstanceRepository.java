package org.chaosforge.repair.store;

import org.chaosforge.repair.domain.ActivityInstance;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** 活动实例 repository：树查询一次取全量后在内存组父子，避免 N+1。 */
public final class ActivityInstanceRepository {

    private final Connection conn;

    public ActivityInstanceRepository(Connection conn) {
        this.conn = conn;
    }

    public void save(ActivityInstance a) {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO activity_instances(activity_instance_id,process_instance_id,
                  parent_activity_instance_id,node_key,node_name,node_state,waiting_user,
                  waiting_since,closed_at,created_at)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT(activity_instance_id) DO UPDATE SET
                  node_state=excluded.node_state, waiting_user=excluded.waiting_user,
                  waiting_since=excluded.waiting_since, closed_at=excluded.closed_at""")) {
            ps.setString(1, a.activityInstanceId());
            ps.setString(2, a.processInstanceId());
            ps.setString(3, a.parentActivityInstanceId());
            ps.setString(4, a.nodeKey());
            ps.setString(5, a.nodeName());
            ps.setString(6, a.nodeState());
            ps.setString(7, a.waitingUser());
            ps.setString(8, a.waitingSince());
            ps.setString(9, a.closedAt());
            ps.setString(10, a.createdAt());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("写活动实例失败：" + e.getMessage(), e);
        }
    }

    /** 一次 SQL 取某实例全部活动节点。 */
    public List<ActivityInstance> listByProcess(String processInstanceId) {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM activity_instances WHERE process_instance_id=? ORDER BY created_at")) {
            ps.setString(1, processInstanceId);
            try (ResultSet rs = ps.executeQuery()) {
                return readAll(rs);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("读活动树失败：" + e.getMessage(), e);
        }
    }

    public List<ActivityInstance> listAll() {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM activity_instances ORDER BY created_at")) {
            return readAll(rs);
        } catch (SQLException e) {
            throw new IllegalStateException("读活动实例失败：" + e.getMessage(), e);
        }
    }

    private List<ActivityInstance> readAll(ResultSet rs) throws SQLException {
        List<ActivityInstance> out = new ArrayList<>();
        while (rs.next()) {
            out.add(new ActivityInstance(rs.getString("activity_instance_id"), rs.getString("process_instance_id"),
                    rs.getString("parent_activity_instance_id"), rs.getString("node_key"),
                    rs.getString("node_name"), rs.getString("node_state"), rs.getString("waiting_user"),
                    rs.getString("waiting_since"), rs.getString("closed_at"), rs.getString("created_at")));
        }
        return out;
    }
}
