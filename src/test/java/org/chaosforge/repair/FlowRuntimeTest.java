package org.chaosforge.repair;

import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.flowcore.FlowRuntime;
import org.chaosforge.repair.flowcore.StateGuard;
import org.chaosforge.repair.flowcore.VariableScope;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FlowRuntimeTest {

    @TempDir
    Path temp;

    @Test
    void sameBusinessKeyStartIsIdempotent() {
        try (Db db = TestDb.open(temp)) {
            FlowRuntime runtime = new FlowRuntime(db);
            var first = runtime.startInstance("REQ-AAAAAAAA", Map.of("asset_code", "AST-1"));
            var second = runtime.startInstance("REQ-AAAAAAAA", Map.of("asset_code", "AST-1"));
            assertEquals(first.processInstanceId(), second.processInstanceId());
            assertEquals(1, second.duplicateStarts());
            assertEquals(1, db.events.list("REQ-AAAAAAAA").stream()
                    .filter(e -> e.action().equals("DUPLICATE_START")).count());
        }
    }

    @Test
    void variableScopeRejectsOutOfScopeAndKeepsValuesAfterSuspend() {
        try (Db db = TestDb.open(temp)) {
            FlowRuntime runtime = new FlowRuntime(db);
            runtime.startInstance("REQ-BBBBBBBB", Map.of("asset_code", "AST-2", "dept_code", "D-1"));
            assertThrows(VariableScope.ScopeException.class, () -> runtime.getVariable("REQ-BBBBBBBB", "unknown_key"));
            runtime.suspend("REQ-BBBBBBBB", "医工甲");
            assertEquals("AST-2", runtime.getVariable("REQ-BBBBBBBB", "asset_code"));
            runtime.activate("REQ-BBBBBBBB", "医工甲");
            assertEquals("AST-2", runtime.getVariable("REQ-BBBBBBBB", "asset_code"));
        }
    }

    @Test
    void activityWaitingSinceIsWrittenAndIllegalTransitionDoesNotChangeState() {
        try (Db db = TestDb.open(temp)) {
            FlowRuntime runtime = new FlowRuntime(db);
            runtime.startInstance("REQ-CCCCCCCC", Map.of("asset_code", "AST-3"));
            var activity = runtime.getActivity("REQ-CCCCCCCC", "wait_dispatch");
            assertNotNull(activity);
            assertNotNull(activity.waitingSince());
            assertTrue(activity.waitedMinutes(LocalDateTime.now()) >= 0);

            assertThrows(StateGuard.IllegalTransitionException.class,
                    () -> runtime.transition("REQ-CCCCCCCC", State.CLOSED, "医工乙", "越级关闭"));
            assertEquals(State.DISPATCHED, db.processes.findByBusinessKey("REQ-CCCCCCCC").state());
            assertEquals(1, db.incidents.countByRepair("REQ-CCCCCCCC"));
        }
    }
}
