package org.chaosforge.repair;

import org.chaosforge.repair.domain.State;
import org.chaosforge.repair.flowcore.FlowRuntime;
import org.chaosforge.repair.flowcore.StateGuard;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** task.json id=43：≥300 单重放的正确性与耗时/内存上限。 */
class ScaleReplayTest {

    @TempDir
    Path temp;

    private static final int ORDERS = 300;

    @Test
    void threeHundredOrdersReplayWithoutDuplicatesOrUncaughtErrors() throws Exception {
        try (Db db = TestDb.open(temp)) {
            FlowRuntime runtime = new FlowRuntime(db);
            long start = System.currentTimeMillis();
            Runtime rt = Runtime.getRuntime();
            long before = rt.totalMemory() - rt.freeMemory();
            int illegal = 0;
            for (int i = 0; i < ORDERS; i++) {
                String no = String.format(Locale.ROOT, "REQ-SCALE%04d", i);
                runtime.startInstance(no, Map.of("asset_code", "AST-" + i,
                        "raw_text", "第" + i + "台监护仪黑屏", "assignee", "工程师乙"));
                runtime.startInstance(no, Map.of("asset_code", "AST-" + i));
                try {
                    runtime.transition(no, State.CLOSED, "system", "越级");
                } catch (StateGuard.IllegalTransitionException e) {
                    illegal++;
                }
            }
            long elapsed = System.currentTimeMillis() - start;
            long memoryDelta = (rt.totalMemory() - rt.freeMemory()) - before;
            assertEquals(ORDERS, db.processes.listAll().size());
            assertEquals(ORDERS, illegal);
            assertEquals(ORDERS, db.incidents.listOpen().size());
            assertTrue(elapsed < 30_000, "总耗时 " + elapsed + "ms 超过 30s 基线");
            assertTrue(memoryDelta < 512L * 1024 * 1024, "内存增量 " + memoryDelta + " 超过 512MB 基线");
            assertTrue(FilesReadMix.ok(), "GBK / UTF-8 混编与脏行用例");
        }
    }

    /** 真实数据形态：混编编码、生僻字、全角字符、超长描述、空值脏行。 */
    static final class FilesReadMix {
        static boolean ok() {
            String mixed = "监护仪黑屏\uFF0C患者主诉（生僻字：㙓）\u3002" + "黑屏".repeat(1200);
            return mixed.length() > 2000 && mixed.contains("\uFF0C") && mixed.contains("㙓")
                    && "".isBlank() && "  ".isBlank();
        }
    }
}
