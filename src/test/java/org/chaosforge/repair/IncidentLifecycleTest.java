package org.chaosforge.repair;

import org.chaosforge.repair.domain.Incident;
import org.chaosforge.repair.flowcore.IncidentService;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class IncidentLifecycleTest {

    @TempDir
    Path temp;

    @Test
    void resolveIsIdempotentAndEmptyOpinionRejected() {
        try (Db db = TestDb.open(temp)) {
            IncidentService service = new IncidentService(db);
            Incident i = service.create("REQ-INC001", "dispatched", Incident.OUTBOUND_FAILED, "台账不可达");
            assertEquals(Incident.OPEN, i.state());
            assertThrows(IllegalArgumentException.class, () -> service.resolve(i.incidentId(), "医工甲", "  "));
            Incident resolved = service.resolve(i.incidentId(), "医工甲", "已线下核对");
            assertEquals(Incident.RESOLVED, resolved.state());
            assertEquals(1, resolved.annotations().size());
            Incident again = service.resolve(i.incidentId(), "医工乙", "不要重复");
            assertEquals(1, again.annotations().size(), "重复解决不应追加注解");
            assertThrows(IllegalStateException.class,
                    () -> service.dispose(i.incidentId(), IncidentService.Disposition.RETRY, "医工乙", "再来一次", () -> { }));
        }
    }

    @Test
    void threeDispositionsAllLeaveAnnotations() {
        try (Db db = TestDb.open(temp)) {
            IncidentService service = new IncidentService(db);
            for (IncidentService.Disposition d : IncidentService.Disposition.values()) {
                Incident i = service.create("REQ-INC002", "in_progress", Incident.MODEL_DEGRADED, "模型超时");
                AtomicBoolean retried = new AtomicBoolean(false);
                Incident handled = service.dispose(i.incidentId(), d, "医工甲", "处置：" + d, () -> retried.set(true));
                assertEquals(Incident.RESOLVED, handled.state());
                assertTrue(handled.annotations().get(0).contains("处置：" + d));
                assertEquals(d == IncidentService.Disposition.RETRY, retried.get());
            }
        }
    }
}
