package org.chaosforge.repair;

import org.chaosforge.repair.audit.AuditExportService;
import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.store.Db;
import org.chaosforge.repair.store.ModelCallRepository;
import org.chaosforge.repair.store.OutboundCallRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=41：时间有序、三链齐全、导出不含患者标识。 */
class AuditExportTest {

    @TempDir
    Path temp;

    @Test
    void mergesThreeChainsIntoOneSanitizedTimeline() throws Exception {
        try (Db db = TestDb.open(temp)) {
            db.events.append("REQ-AUDIT1", "accepted", "工程师乙", "STATE_TRANSITION", "患者姓名张三在ICU");
            db.events.append("REQ-AUDIT1", "verification", "科室丙", "SIGNOFF_SYNCED", "验收通过");
            db.outbound.save(new OutboundCallRepository.Call("C-1", "REQ-AUDIT1", "/api/v1/repair-orders",
                    "POST", "key-1", "repair_no(9)", 200, 120, 1, "SUCCESS", "", "2026-12-23T08:00:01"));
            db.modelCalls.save(new ModelCallRepository.Call("R-1", "REQ-AUDIT1", "stub", "m1", "fault-card-v3",
                    "params", 80, 10, 5, "ih", "oh", "OK", false, "", 1, null, "2026-12-23T08:00:02"));

            System.setProperty("erd.home", temp.toString());
            try {
                var service = new AuditExportService(db, new AppConfig(Map.of()));
                Path file = service.exportRepair("REQ-AUDIT1");
                assertTrue(Files.exists(file));
                String csv = Files.readString(file);
                assertTrue(csv.contains("节点事件"));
                assertTrue(csv.contains("外呼审计"));
                assertTrue(csv.contains("模型调用"));
                assertFalse(csv.contains("患者姓名张三"));
                assertTrue(AuditExportService.sanitize("患者姓名张三").contains("[已脱敏]"));
                int first = csv.indexOf("STATE_TRANSITION");
                int second = csv.indexOf("SUCCESS");
                int third = csv.indexOf("stub");
                assertTrue(first < second && second < third, "按 ISO 时间升序：" + csv);

                Path batch = service.exportBatch("2026-12-01", "2026-12-31");
                assertTrue(Files.readString(batch).contains("REQ-AUDIT1"));
            } finally {
                System.clearProperty("erd.home");
            }
        }
    }
}
