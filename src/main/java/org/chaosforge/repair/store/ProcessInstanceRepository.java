package org.chaosforge.repair.store;

import org.chaosforge.repair.domain.ProcessInstance;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.json.Json;
import org.chaosforge.repair.json.JsonParser;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 流程实例 repository：business_key 唯一，保证同单重复启动幂等。 */
public final class ProcessInstanceRepository {

    private final Connection conn;

    public ProcessInstanceRepository(Connection conn) {
        this.conn = conn;
    }

    public void save(ProcessInstance p) {
        String sql = """
                INSERT INTO process_instances(process_instance_id,process_definition_key,business_key,
                  spec_version,state,suspended,duplicate_starts,variables_json,created_at)
                VALUES (?,?,?,?,?,?,?,?,?)
                ON CONFLICT(business_key) DO UPDATE SET state=excluded.state,
                  suspended=excluded.suspended, duplicate_starts=excluded.duplicate_starts,
                  variables_json=excluded.variables_json""";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, p.processInstanceId());
            ps.setString(2, p.processDefinitionKey());
            ps.setString(3, p.businessKey());
            ps.setString(4, p.specVersion());
            ps.setString(5, p.state().apiValue());
            ps.setInt(6, p.suspended() ? 1 : 0);
            ps.setInt(7, p.duplicateStarts());
            ps.setString(8, toJson(p.variables()));
            ps.setString(9, p.createdAt());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("写流程实例失败：" + e.getMessage(), e);
        }
    }

    public ProcessInstance findByBusinessKey(String repairNo) {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM process_instances WHERE business_key=?")) {
            ps.setString(1, repairNo);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? read(rs) : null;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("读流程实例失败：" + e.getMessage(), e);
        }
    }

    public ProcessInstance findById(String processInstanceId) {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM process_instances WHERE process_instance_id=?")) {
            ps.setString(1, processInstanceId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? read(rs) : null;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("按 ID 读流程实例失败：" + e.getMessage(), e);
        }
    }

    public List<ProcessInstance> listAll() {
        try (var st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM process_instances ORDER BY created_at")) {
            List<ProcessInstance> out = new ArrayList<>();
            while (rs.next()) {
                out.add(read(rs));
            }
            return out;
        } catch (SQLException e) {
            throw new IllegalStateException("列出流程实例失败：" + e.getMessage(), e);
        }
    }

    public void incrementDuplicate(String businessKey) {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE process_instances SET duplicate_starts=duplicate_starts+1 WHERE business_key=?")) {
            ps.setString(1, businessKey);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("记录重复启动失败：" + e.getMessage(), e);
        }
    }

    private ProcessInstance read(ResultSet rs) throws SQLException {
        Map<String, Object> vars = fromJson(rs.getString("variables_json"));
        return new ProcessInstance(rs.getString("process_instance_id"), rs.getString("process_definition_key"),
                rs.getString("business_key"), rs.getString("spec_version"), State.fromApi(rs.getString("state")),
                rs.getInt("suspended") != 0, rs.getInt("duplicate_starts"), vars, rs.getString("created_at"));
    }

    private static String toJson(Map<String, Object> vars) {
        Json.Obj obj = Json.obj();
        vars.forEach(obj::put);
        return obj.toString();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fromJson(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        Object parsed = JsonParser.parse(json);
        return parsed instanceof Map<?, ?> map ? (Map<String, Object>) map : new LinkedHashMap<>();
    }
}
