package org.chaosforge.repair.store;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 节点事件 repository：审计三链之一。 */
public final class NodeEventRepository {

    public record Event(long id, String repairNo, String node, String actor, String action,
                        String detail, String createdAt) {
    }

    private final Connection conn;

    public NodeEventRepository(Connection conn) {
        this.conn = conn;
    }

    public void append(String repairNo, String node, String actor, String action, String detail) {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO node_events(repair_no,node,actor,action,detail,created_at) VALUES (?,?,?,?,?,?)")) {
            ps.setString(1, repairNo);
            ps.setString(2, node);
            ps.setString(3, actor);
            ps.setString(4, action);
            ps.setString(5, detail);
            ps.setString(6, LocalDateTime.now().toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("写节点事件失败：" + e.getMessage(), e);
        }
    }

    public List<Event> list(String repairNo) {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM node_events WHERE repair_no=? ORDER BY id")) {
            ps.setString(1, repairNo);
            try (ResultSet rs = ps.executeQuery()) {
                return readAll(rs);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("读节点事件失败：" + e.getMessage(), e);
        }
    }

    public List<Event> listAll() {
        try (var st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM node_events ORDER BY id")) {
            return readAll(rs);
        } catch (SQLException e) {
            throw new IllegalStateException("读节点事件失败：" + e.getMessage(), e);
        }
    }

    private List<Event> readAll(ResultSet rs) throws SQLException {
        List<Event> out = new ArrayList<>();
        while (rs.next()) {
            out.add(new Event(rs.getLong("id"), rs.getString("repair_no"), rs.getString("node"),
                    rs.getString("actor"), rs.getString("action"), rs.getString("detail"),
                    rs.getString("created_at")));
        }
        return out;
    }
}
