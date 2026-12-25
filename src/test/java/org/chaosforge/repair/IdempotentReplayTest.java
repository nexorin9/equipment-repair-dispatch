package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.connector.FieldMapper;
import org.chaosforge.repair.connector.HttpTransport;
import org.chaosforge.repair.connector.OutboundConnector;
import org.chaosforge.repair.connector.RetryPolicy;
import org.chaosforge.repair.connector.WritebackQueue;
import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.flowcore.FlowRuntime;
import org.chaosforge.repair.flowcore.StateGuard;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=42：重复投递只一单一实例一次回写，越级拒绝且状态不变。 */
class IdempotentReplayTest {

    @TempDir
    Path temp;

    @Test
    void tripleReplayKeepsOneInstanceAndQueueItem() throws Exception {
        try (Db db = TestDb.open(temp)) {
            FlowRuntime runtime = new FlowRuntime(db);
            for (int i = 0; i < 3; i++) {
                runtime.startInstance("REQ-REPLAY3", Map.of("asset_code", "AST-1", "assignee", "医工甲"));
            }
            assertEquals(1, db.processes.listAll().size());
            assertEquals(2, db.processes.findByBusinessKey("REQ-REPLAY3").duplicateStarts());

            var mapper = new FieldMapper(Path.of("config/field-mapping.yaml"));
            Map<String, Object> vars = Map.of("repair_no", "REQ-REPLAY3", "asset_code", "AST-1",
                    "dept_code", "ICU", "priority", "p2", "fault_card", "{}", "state", "dispatched");
            OutboundConnector.Request request = new OutboundConnector.Request("writeRepairOrder",
                    "/api/v1/repair-orders", "POST", Map.of(), mapper.request("writeRepairOrder", vars).toString(),
                    "REQ-REPLAY3", "same-key");
            WritebackQueue queue = new WritebackQueue(db);
            assertTrue(queue.enqueue("REQ-REPLAY3", request, "台账不可达", 3));
            assertFalse(queue.enqueue("REQ-REPLAY3", request, "台账不可达", 3));
            assertEquals(1, db.pending.countPending());
        }
    }

    @Test
    void illegalJumpIsRejectedAndStateUnchanged() throws Exception {
        try (Db db = TestDb.open(temp)) {
            FlowRuntime runtime = new FlowRuntime(db);
            runtime.startInstance("REQ-ILLEGAL", Map.of("asset_code", "AST-1"));
            assertThrows(StateGuard.IllegalTransitionException.class,
                    () -> runtime.transition("REQ-ILLEGAL", State.CLOSED, "operator", "越级关闭"));
            assertEquals(State.DISPATCHED, db.processes.findByBusinessKey("REQ-ILLEGAL").state());
            assertThrows(StateGuard.IllegalTransitionException.class,
                    () -> runtime.transition("REQ-ILLEGAL", State.PENDING_VERIFICATION, "operator", "跳级"));
            assertEquals(State.DISPATCHED, db.processes.findByBusinessKey("REQ-ILLEGAL").state());
            assertEquals(2, db.incidents.listByRepair("REQ-ILLEGAL").stream()
                    .filter(i -> i.type().equals(Incident.ILLEGAL_TRANSITION)).count());

            assertThrows(FieldMapper.MappingException.class,
                    () -> new FieldMapper(Path.of("config/field-mapping.yaml"))
                            .request("writeRepairOrder", Map.of("repair_no", "REQ-ILLEGAL")));
            assertEquals(0, db.outbound.list("REQ-ILLEGAL").size(), "映射缺字段时不发请求");
        }
    }
}
