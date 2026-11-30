package com.soulrend;

import org.junit.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class NpcItemEvidenceSignalsTest {
    @Test public void serverThenClientDoesNotDuplicate() {
        var s = new NpcItemEvidenceSignals();
        assertTrue(s.server(12, 10));
        s.client(12, 11, () -> fail("duplicate"));
        assertTrue(s.expire(13).isEmpty());
    }

    @Test public void clientThenServerUsesAuthoritativeLoot() {
        var s = new NpcItemEvidenceSignals();
        s.client(12, 10, () -> fail("duplicate"));
        assertTrue(s.server(12, 11));
        assertTrue(s.expire(13).isEmpty());
    }

    @Test public void unrelatedServerDoesNotSuppressLaterClientOnlyDrop() {
        var s = new NpcItemEvidenceSignals();
        var count = new AtomicInteger();
        assertTrue(s.server(11, 10));
        s.client(12, 11, count::incrementAndGet);
        assertTrue(s.expire(12).isEmpty());
        s.expire(13).forEach(Runnable::run);
        assertEquals(1, count.get());
        assertTrue(s.expire(14).isEmpty());
        assertFalse(s.server(12, 14));
    }

    @Test public void sameTickServerEventsRemainIndependent() {
        var s = new NpcItemEvidenceSignals();
        assertTrue(s.server(12, 10));
        assertTrue(s.server(12, 10));
        s.client(12, 10, () -> fail("duplicate"));
        s.client(12, 10, () -> fail("duplicate"));
        assertTrue(s.expire(12).isEmpty());
    }

    @Test public void resetDiscardsUnmatchedObservations() {
        var s = new NpcItemEvidenceSignals();
        s.client(12, 10, () -> fail("old character"));
        s.clear();
        assertTrue(s.expire(12).isEmpty());
        s.client(12, 100, () -> fail("old game clock"));
        assertTrue(s.expire(1).isEmpty());
    }
}
