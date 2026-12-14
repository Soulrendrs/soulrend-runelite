package com.soulrend.overhaul.notifications;

import com.soulrend.overhaul.EventKey;
import org.junit.Test;
import java.time.Instant;
import java.util.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import static org.junit.Assert.*;

public class ActivityStoreTest {
    private static final EventKey BINGO = new EventKey(EventKey.CLASSIC_BINGO, 7);
    private static final EventKey BUDGET = new EventKey(EventKey.LOWER_THE_BETTER, 7);
    private static EventActivity item(EventKey key, String id, EventActivity.Kind kind, EventActivity.Status status) {
        return new EventActivity(key, "Event", id, "tile", kind, status, Instant.EPOCH, "Update", "Details", 50);
    }
    private static EventActivity progress(EventKey key, String id) {
        return item(key, id, EventActivity.Kind.OBJECTIVE_PROGRESS, EventActivity.Status.CONFIRMED);
    }
    private static ActivityStore.Scope start(ActivityStore store, boolean budget) {
        ActivityStore.Scope scope = store.reset(true, budget);
        assertEquals(ActivityStore.Delivery.ACCEPTED, store.baseline(scope, Collections.emptyList()));
        return scope;
    }

    @Test public void typedScopeAndProgressAggregation() {
        ActivityStore store = new ActivityStore();
        ActivityStore.Scope scope = start(store, true);
        for (int i = 0; i < 50; i++) store.accept(scope, progress(BINGO, "p" + i));
        store.accept(scope, progress(BUDGET, "p49"));
        assertEquals(ActivityStore.Delivery.DUPLICATE, store.accept(scope, progress(BINGO, "p49")));
        assertEquals("p49", store.poll(scope).id);
        assertEquals(BUDGET, store.poll(scope).event);
        assertNull(store.poll(scope));
        assertEquals(51, store.snapshot(scope).size());
    }

    @Test public void baselineReconnectAndAccountSwitchAreSilent() {
        ActivityStore store = new ActivityStore();
        ActivityStore.Scope a = store.reset(true, false);
        EventActivity old = progress(BINGO, "old");
        assertEquals(ActivityStore.Delivery.NEED_BASELINE, store.accept(a, old));
        store.baseline(a, Collections.singletonList(old));
        assertNull(store.poll(a));
        assertEquals(ActivityStore.Delivery.DUPLICATE, store.accept(a, old));
        ActivityStore.Scope b = store.reconnect(a);
        assertEquals(ActivityStore.Delivery.STALE, store.accept(a, progress(BINGO, "late")));
        store.baseline(b, Collections.singletonList(old));
        assertNull(store.poll(b));
        assertEquals(ActivityStore.Delivery.DUPLICATE, store.accept(b, old));
        ActivityStore.Scope c = start(store, false);
        assertTrue(store.snapshot(b).isEmpty());
        assertTrue(store.snapshot(c).isEmpty());
        store.close();
        assertEquals(ActivityStore.Delivery.STALE, store.accept(c, old));
    }

    @Test public void authorityAndInvalidation() {
        ActivityStore store = new ActivityStore();
        ActivityStore.Scope scope = start(store, false);
        EventActivity upload = item(BINGO, "upload", EventActivity.Kind.PROOF_SUBMITTED, EventActivity.Status.UPLOADED);
        assertFalse(upload.achievement());
        store.accept(scope, upload);
        assertNull(store.poll(scope));
        EventActivity complete = item(BINGO, "complete", EventActivity.Kind.OBJECTIVE_COMPLETED, EventActivity.Status.CONFIRMED);
        assertTrue(complete.achievement());
        store.accept(scope, complete);
        EventActivity invalid = item(BINGO, "invalid", EventActivity.Kind.OBJECTIVE_COMPLETED, EventActivity.Status.INVALIDATED);
        assertTrue(store.isCurrent(scope, complete));
        store.accept(scope, invalid);
        assertFalse(store.isCurrent(scope, complete));
        assertSame(invalid, store.poll(scope));
        assertNull(store.poll(scope));
        assertFalse(invalid.achievement());
        assertEquals(ActivityStore.Delivery.DISABLED, store.accept(scope, progress(BUDGET, "x")));
        try {
            item(BINGO, "fake", EventActivity.Kind.PERSONAL_BEST, EventActivity.Status.LOCAL_PENDING);
            fail("Unconfirmed achievement accepted");
        } catch (IllegalArgumentException expected) { }
    }

    @Test public void queueAndHistoryBoundedAndDedupFailsSilent() {
        ActivityStore store = new ActivityStore();
        ActivityStore.Scope scope = start(store, false);
        for (int i = 0; i < ActivityStore.DEDUP_LIMIT; i++)
            store.accept(scope, new EventActivity(BINGO, "Event", "n" + i, "subject" + i,
                    EventActivity.Kind.EVENT_STARTED, EventActivity.Status.CONFIRMED,
                    Instant.EPOCH, "Update", "", -1));
        int count = 0;
        while (store.poll(scope) != null) count++;
        assertEquals(ActivityStore.QUEUE_LIMIT, count);
        assertEquals(ActivityStore.HISTORY_LIMIT, store.snapshot(scope).size());
        assertEquals(ActivityStore.Delivery.DUPLICATE, store.accept(scope,
                item(BINGO, "n0", EventActivity.Kind.EVENT_STARTED, EventActivity.Status.CONFIRMED)));
        assertEquals(ActivityStore.Delivery.SATURATED, store.accept(scope, progress(BINGO, "overflow")));
        assertTrue(store.saturated(scope));
        assertNull(store.poll(scope));
    }

    @Test public void soundGatesAndReducedMotionPaint() throws Exception {
        EventActivity a = item(BINGO, "completion", EventActivity.Kind.OBJECTIVE_COMPLETED, EventActivity.Status.CONFIRMED);
        EnumSet<FeedbackSounds.Cue> all = EnumSet.allOf(FeedbackSounds.Cue.class);
        assertEquals(FeedbackSounds.Cue.OBJECTIVE_COMPLETE, FeedbackSounds.select(a, false, false, true, 25, all));
        assertNull(FeedbackSounds.select(a, true, false, true, 25, all));
        assertNull(FeedbackSounds.select(a, false, true, true, 25, all));
        assertNull(FeedbackSounds.select(a, false, false, false, 25, all));
        assertNull(FeedbackSounds.select(a, false, false, true, 0, all));
        SwingUtilities.invokeAndWait(() -> {
            FeedbackCard card = new FeedbackCard(a, null);
            card.setSize(200, 104);
            card.frame(0, true);
            BufferedImage image = new BufferedImage(200, 104, BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D g = image.createGraphics();
            try { card.paint(g); } finally { g.dispose(); }
            assertNotEquals(0, image.getRGB(100, 40) >>> 24);
            ActivityPanel panel = new ActivityPanel();
            panel.update(Collections.singletonList(a));
            panel.dispose();
        });
    }
}
