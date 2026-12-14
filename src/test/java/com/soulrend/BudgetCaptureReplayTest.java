package com.soulrend;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

import static org.junit.Assert.*;

/** QA-12: only a response that never arrived is replayed, exactly once. */
public class BudgetCaptureReplayTest {
    private static BudgetPilotTransport.LostResponse lost() {
        return new BudgetPilotTransport.LostResponse(new IOException("reset"));
    }

    @Test public void lostResponseIsReplayedOnceAndReceiptIsUsed() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        JsonObject receipt = new JsonObject();
        JsonObject result = BudgetPilotController.replayOnceIfLost(() -> {
            if (calls.incrementAndGet() == 1) throw lost();
            return receipt;
        });
        assertSame(receipt, result);
        assertEquals(2, calls.get());
    }

    @Test public void secondLossFailsClosed() {
        AtomicInteger calls = new AtomicInteger();
        try {
            BudgetPilotController.replayOnceIfLost(() -> { calls.incrementAndGet(); throw lost(); });
            fail("A second loss must not be retried");
        } catch (IOException expected) {
            assertEquals(2, calls.get());
        }
    }

    @Test public void refusalIsNeverReplayed() {
        AtomicInteger calls = new AtomicInteger();
        try {
            BudgetPilotController.replayOnceIfLost(() -> {
                calls.incrementAndGet();
                throw new IOException("Capture request refused (HTTP 409)");
            });
            fail("A refusal must fail closed");
        } catch (IOException expected) {
            assertFalse(expected instanceof BudgetPilotTransport.LostResponse);
            assertEquals(1, calls.get());
        }
    }

    @Test public void receiptValidationStillAppliesToReplayedReceipt() throws Exception {
        JsonObject wrong = new JsonObject();
        wrong.addProperty("attempt_id", 7);
        wrong.addProperty("attempt_number", 1);
        wrong.addProperty("next_sequence", 3);
        wrong.addProperty("status", "capturing");
        AtomicInteger calls = new AtomicInteger();
        JsonObject replayed = BudgetPilotController.replayOnceIfLost(() -> {
            if (calls.incrementAndGet() == 1) throw lost();
            return wrong;
        });
        // A replayed receipt for a different sequence is still rejected by the strict check.
        assertFalse(BudgetPilotController.acknowledges(replayed, 7, 1, 10, "capturing"));
        assertTrue(BudgetPilotController.acknowledges(replayed, 7, 1, 3, "capturing"));
    }
}
