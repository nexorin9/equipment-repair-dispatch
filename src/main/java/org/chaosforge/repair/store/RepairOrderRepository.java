package org.chaosforge.repair.store;

import org.chaosforge.repair.domain.RepairOrder;
import org.chaosforge.repair.domain.State;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** 工单 repository：repair_no 主键幂等 upsert。 */
public final class RepairOrderRepository {

    private final Connection conn;

    public RepairOrderRepository(Connection conn) {
        this.conn = conn;
    }

    public void save(RepairOrder o) {
        String sql = """
                INSERT INTO repair_orders(repair_no,reported_at,asset_code,dept_code,dept_name,priority,state,
                  assigned_engineer,disposal_note,closed_at,sync_state,receipt_no,accepted_state,
                  fault_card_json,spec_version,pending_reason,created_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT(repair_no) DO UPDATE SET
                  priority=excluded.priority, state=excluded.state, asset_code=excluded.asset_code,
                  dept_code=excluded.dept_code, dept_name=excluded.dept_name,
                  assigned_engineer=excluded.assigned_engineer, disposal_note=excluded.disposal_note,
                  closed_at=excluded.closed_at, sync_state=excluded.sync_state,
                  receipt_no=excluded.receipt_no, accepted_state=excluded.accepted_state,
                  fault_card_json=excluded.fault_card_json, spec_version=excluded.spec_version,
                  pending_reason=excluded.pending_reason""";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, o.repairNo());
            ps.setString(2, o.reportedAt());
            ps.setString(3, o.assetCode());
            ps.setString(4, o.deptCode());
            ps.setString(5, o.deptName());
            ps.setString(6, o.priority());
            ps.setString(7, o.state().apiValue());
            ps.setString(8, o.assignedEngineer());
            ps.setString(9, o.disposalNote());
            ps.setString(10, o.closedAt());
            ps.setString(11, o.syncState() == null ? "LOCAL" : o.syncState());
            ps.setString(12, o.receiptNo());
            ps.setString(13, o.acceptedState());
            ps.setString(14, o.faultCardJson());
            ps.setString(15, o.specVersion());
            ps.setString(16, o.pendingReason());
            ps.setString(17, o.createdAt());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("写工单失败 " + o.repairNo() + "：" + e.getMessage(), e);
        }
    }

    public RepairOrder find(String repairNo) {
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM repair_orders WHERE repair_no=?")) {
            ps.setString(1, repairNo);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? read(rs) : null;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("读工单失败：" + e.getMessage(), e);
        }
    }

    public List<RepairOrder> listAll() {
        return query("SELECT * FROM repair_orders ORDER BY created_at, repair_no");
    }

    public List<RepairOrder> listByState(State state) {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM repair_orders WHERE state=? ORDER BY created_at")) {
            ps.setString(1, state.apiValue());
            try (ResultSet rs = ps.executeQuery()) {
                return readAll(rs);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("按状态读工单失败：" + e.getMessage(), e);
        }
    }

    public int count() {
        return scalar("SELECT COUNT(*) FROM repair_orders");
    }

    private List<RepairOrder> query(String sql) {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return readAll(rs);
        } catch (SQLException e) {
            throw new IllegalStateException("读工单列表失败：" + e.getMessage(), e);
        }
    }

    private List<RepairOrder> readAll(ResultSet rs) throws SQLException {
        List<RepairOrder> list = new ArrayList<>();
        while (rs.next()) {
            list.add(read(rs));
        }
        return list;
    }

    private RepairOrder read(ResultSet rs) throws SQLException {
        return new RepairOrder(
                rs.getString("repair_no"), rs.getString("reported_at"), rs.getString("asset_code"),
                rs.getString("dept_code"), rs.getString("dept_name"), rs.getString("priority"),
                State.fromApi(rs.getString("state")), rs.getString("assigned_engineer"),
                rs.getString("disposal_note"), rs.getString("closed_at"), rs.getString("sync_state"),
                rs.getString("receipt_no"), rs.getString("accepted_state"),
                rs.getString("fault_card_json"), rs.getString("spec_version"),
                rs.getString("pending_reason"), rs.getString("created_at"));
    }

    private int scalar(String sql) {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        } catch (SQLException e) {
            throw new IllegalStateException("统计失败：" + e.getMessage(), e);
        }
    }
}
