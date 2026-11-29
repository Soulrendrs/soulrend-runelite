package com.soulrend;

import org.junit.Test;
import static org.junit.Assert.*;

public class QueuedEvidenceProgressTest {
    @Test public void oneCaptureAcrossEventsAndTilesSettlesIndependently() {
        var p = new OptimisticProgress();
        p.queued("shared", "token", "My Player", 1, 2, 100);
        p.queued("shared", "token", "my_player", 1, 2, 101);
        p.queued("shared", "token", "My Player", 1, 3, 100);
        p.queued("shared", "token", "My Player", 2, 4, 100);
        p.queued("shared", "other", "My Player", 1, 2, 100);
        assertEquals(1L, p.queuedCount("token", "My Player", 1, 2, 102));
        assertEquals(1L, p.queuedCount("token", "My Player", 1, 3, 102));
        assertEquals(1L, p.queuedCount("token", "My Player", 2, 4, 102));
        p.settled("shared", "token", "my_player", 1, 2);
        assertEquals(0L, p.queuedCount("token", "My Player", 1, 2, 103));
        assertEquals(1L, p.queuedCount("token", "My Player", 1, 3, 103));
        assertEquals(1L, p.queuedCount("token", "My Player", 2, 4, 103));
        assertEquals(1L, p.queuedCount("other", "My Player", 1, 2, 103));
    }

    @Test public void queuedCaptureDoesNotChangeConfirmedProgress() {
        var p = new OptimisticProgress();
        p.queued("id", "token", "Player", 1, 2, 100);
        p.queued("id", "token", "Player", 1, 2, 101);
        assertEquals(1L, p.queuedCount("token", "Player", 1, 2, 102));
        assertEquals(0L, p.queuedCount("other", "Player", 1, 2, 102));
        assertEquals(0L, p.queuedCount("token", "Other", 1, 2, 102));
        assertEquals(0L, p.queuedCount("token", "Player", 3, 2, 102));
        assertEquals(5L, p.apply(2, 5, 102));
        p.settled("id", "token", "Player", 1, 2);
        assertEquals(0L, p.queuedCount("token", "Player", 1, 2, 103));
        p.queued("second", "token", "Player", 1, 2, 100);
        assertEquals(0L, p.queuedCount("token", "Player", 1, 2, 101 + OptimisticProgress.TTL_MS));
    }
}