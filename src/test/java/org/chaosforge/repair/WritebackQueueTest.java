package org.chaosforge.repair;

import org.chaosforge.repair.connector.OutboundConnector;
import org.chaosforge.repair.connector.RetryPolicy;
import org.chaosforge.repair.connector.WritebackQueue;
import org.chaosforge.repair.store.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WritebackQueueTest {

    @TempDir
    Path temp;

    @Test
    void exhaustedRetriesEnterQueueAndReplayReusesSameKey() {
        try (Db db = TestDb.open(temp)) {
            WritebackQueue queue = new WritebackQueue(db);
            OutboundConnector.Request request = new OutboundConnector.Request("ledgerWrite", "http://ledger/repair-orders",
                    "POST", Map.of(), "{\"repair_no\":\"REQ-Q\"}", "REQ-Q", "same-key");
            queue.enqueue("REQ-Q", request, "台账超时", 3);
            assertEquals(1, db.pending.countPending());
            var item = db.pending.listAll().get(0);
            assertEquals("same-key", item.idempotencyKey());
            assertTrue(LocalDateTime.parse(item.nextRetryAt()).isAfter(LocalDateTime.now().minusMinutes(20)));

            OutboundConnector stub = new OutboundConnector() {
                @Override
                public Response execute(Request r) {
                    assertEquals("same-key", r.idempotencyKey());
                    return new Response(200, "{\"receipt_no\":\"R-1\"}", 1, 10, "SUCCESS", "");
                }

                @Override
                public String name() {
                    return "stub";
                }
            };
            assertTrue(queue.replay(item, stub));
            assertEquals(0, db.pending.countPending());
            assertTrue(db.events.list("REQ-Q").stream().anyMatch(e -> e.action().equals("WRITEBACK_REPLAYED")));
        }
    }

    @Test
    void fourxxIsNotRetriedAndNextRetryAdvances() {
        RetryPolicy policy = RetryPolicy.defaults();
        assertFalse(policy.shouldRetryStatus(400));
        assertFalse(policy.shouldRetryStatus(403));
        assertTrue(policy.shouldRetryStatus(429));
        assertTrue(policy.shouldRetryStatus(503));
        assertEquals(100, policy.delayMs(1));
        assertEquals(200, policy.delayMs(2));
        assertTrue(WritebackQueue.nextRetry(3).isAfter(WritebackQueue.nextRetry(1)));
    }
}
