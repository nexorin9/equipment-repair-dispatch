package org.chaosforge.repair.store;

import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.json.Json;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** incident repository：resolve 幂等，重复解决不产生第二条记录。 */
public final class IncidentRepository {

    private final Connection conn;

    public IncidentRepository(Connection conn) {
        this.conn = conn;
    }

    public void save(Incident i) {
        Json.Arr annotations = Json.arr();
        i.annotations().forEach(annotations::add);
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO incidents(incident_id,repair_no,node_key,type,state,reason,annotation,
                  operator,created_at,resolved_at)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT(incident_id) DO UPDATE SET state=excluded.state,
                  annotation=excluded.annotation, operator=excluded.operator,
                  resolved_at=excluded.resolved_at""")) {
            ps.setString(1, i.incidentId());
            ps.setString(2, i.repairNo());
            ps.setString(3, i.nodeKey());
            ps.setString(4, i.type());
            ps.setString(5, i.state());
            ps.setString(6, i.reason());
            ps.setString(7, annotations.toString());
            ps.setString(8, i.operator());
            ps.setString(9, i.createdAt());
            ps.setString(10, i.resolvedAt());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("写 incident 失败：" + e.getMessage(), e);
        }
    }

    public Incident find(String id) {
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM incidents WHERE incident_id=?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? read(rs) : null;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("读 incident 失败：" + e.getMessage(), e);
        }
    }

    public List<Incident> listByRepair(String repairNo) {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM incidents WHERE repair_no=? ORDER BY created_at")) {
            ps.setString(1, repairNo);
            try (ResultSet rs = ps.executeQuery()) {
                return readAll(rs);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("读 incident 列表失败：" + e.getMessage(), e);
        }
    }

    public List<Incident> listOpen() {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM incidents WHERE state='OPEN' ORDER BY created_at")) {
            try (ResultSet rs = ps.executeQuery()) {
                return readAll(rs);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("读未解决 incident 失败：" + e.getMessage(), e);
        }
    }

    public int countByRepair(String repairNo) {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM incidents WHERE repair_no=?")) {
            ps.setString(1, repairNo);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("统计 incident 失败：" + e.getMessage(), e);
        }
    }

    private List<Incident> readAll(ResultSet rs) throws SQLException {
        List<Incident> out = new ArrayList<>();
        while (rs.next()) {
            out.add(read(rs));
        }
        return out;
    }

    private Incident read(ResultSet rs) throws SQLException {
        List<String> annotations = new ArrayList<>();
        String raw = rs.getString("annotation");
        if (raw != null && raw.startsWith("[")) {
            for (Object o : org.chaosforge.repair.json.JsonParser.array(raw)) {
                annotations.add(String.valueOf(o));
            }
        }
        return new Incident(rs.getString("incident_id"), rs.getString("repair_no"), rs.getString("node_key"),
                rs.getString("type"), rs.getString("state"), rs.getString("reason"), annotations,
                rs.getString("operator"), rs.getString("created_at"), rs.getString("resolved_at"));
    }
}
