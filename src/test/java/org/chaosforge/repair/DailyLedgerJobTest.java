package org.chaosforge.repair;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.domain.RepairOrder;
import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.jobs.DailyLedgerJob;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=31：停机口径随产物落盘，跨日统计与工单数一致。 */
class DailyLedgerJobTest {

    @TempDir
    Path temp;

    @Test
    void ledgerCsvContainsCaliberAndCrossDayCalculation() throws Exception {
        try (Db db = TestDb.open(temp)) {
            String day = LocalDateTime.now().minusDays(1).toLocalDate().toString();
            String reported = day + "T08:00:00";
            db.orders.save(new RepairOrder("REQ-DAILY1", reported, "AST-1", "ICU", "重症医学科", "p2",
                    State.CLOSED, "工程师乙", "换件", day + "T10:30:00", "SYNCED", "R-1", "closed",
                    "{}", "1.0.0", null, reported));
            System.setProperty("erd.home", temp.toString());
            try {
                var job = new DailyLedgerJob(db, new AppConfig(Map.of()));
                job.run("2026-12-22 08:00");
                Path file = temp.resolve("out/ledger/" + day + "-停机时长台账.csv");
                assertTrue(Files.exists(file));
                String csv = Files.readString(file);
                assertTrue(csv.contains(DailyLedgerJob.CALIBER));
                assertTrue(csv.contains("REQ-DAILY1"));
                assertTrue(csv.contains("150"));
            } finally {
                System.clearProperty("erd.home");
            }
        }
    }
}
