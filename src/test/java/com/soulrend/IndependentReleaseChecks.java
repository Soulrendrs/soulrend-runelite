package com.soulrend;

import com.soulrend.overhaul.EventCatalog;
import com.soulrend.overhaul.EventDescriptor;
import com.soulrend.overhaul.EventKey;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static com.soulrend.overhaul.EventDescriptor.Capability.*;
import static com.soulrend.overhaul.EventDescriptor.Eligibility.*;
import static com.soulrend.overhaul.EventDescriptor.Phase.*;
import static com.soulrend.overhaul.EventDescriptor.Registration.OPEN;

/** Synthetic, offline, independent release assertions; no RuneLite client or HTTP. */
public final class IndependentReleaseChecks {
    private int checks;
    private void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }
    private void rejects(Class<? extends RuntimeException> type, Runnable action) {
        try { action.run(); } catch (RuntimeException e) {
            check(type.isInstance(e), "Unexpected exception " + e); return;
        }
        throw new AssertionError("Expected " + type.getName());
    }
    public static void main(String[] args) {
        IndependentReleaseChecks suite = new IndependentReleaseChecks();
        suite.capabilityMatrix(); suite.staleCatalog(); suite.captureBoundaries(); suite.killBoundaries();
        System.out.println("Independent release checks: " + suite.checks + " passed");
    }
    private void capabilityMatrix() {
        for (String type : List.of("classic_bingo", "lower_the_better", "future_event")) {
            boolean classic = type.equals("classic_bingo"), budget = type.equals("lower_the_better");
            for (var phase : EventDescriptor.Phase.values())
                for (var registration : EventDescriptor.Registration.values())
                    for (var eligibility : EventDescriptor.Eligibility.values())
                        for (var capability : EventDescriptor.Capability.values()) {
                            boolean expected = false;
                            if ((classic || budget) && phase != EventDescriptor.Phase.UNKNOWN) {
                                if (capability == VIEW_DETAILS) expected = true;
                                else if (eligibility == ELIGIBLE) {
                                    switch (capability) {
                                        case REQUEST_REGISTRATION: expected = phase == UPCOMING && registration == OPEN; break;
                                        case VIEW_BOARD: expected = classic && phase != CANCELLED; break;
                                        case EDIT_PLAN: expected = classic && (phase == UPCOMING || phase == ACTIVE); break;
                                        case SUBMIT_EVIDENCE: expected = classic && phase == ACTIVE; break;
                                        case RECORD_ATTEMPT: expected = budget && phase == ACTIVE; break;
                                        default: break;
                                    }
                                }
                            }
                            var key = new EventKey(type, 42);
                            var granted = new EventDescriptor(key, "Synthetic", phase, registration, eligibility, Set.of(capability));
                            var denied = new EventDescriptor(key, "Synthetic", phase, registration, eligibility, Set.of());
                            check(granted.allows(capability) == expected, "Grant matrix: " + key + " " + phase + " " + registration + " " + eligibility + " " + capability);
                            check(!denied.allows(capability), "Missing grant");
                        }
        }
    }
    private void staleCatalog() {
        var catalog = new EventCatalog();
        var classic = new EventKey("classic_bingo", 42);
        var budget = new EventKey("lower_the_better", 42);
        var grants = EnumSet.of(VIEW_DETAILS, SUBMIT_EVIDENCE);
        var a = new EventDescriptor(classic, "Synthetic A", ACTIVE, OPEN, ELIGIBLE, grants);
        var b = new EventDescriptor(budget, "Synthetic B", ACTIVE, OPEN, ELIGIBLE, Set.of(RECORD_ATTEMPT));
        grants.clear();
        var rows = new ArrayList<>(List.of(a,b));
        long first = catalog.beginRefresh();
        check(catalog.publish(first, rows), "Typed IDs may coexist"); rows.clear();
        check(catalog.snapshot().size() == 2, "Snapshot copied");
        check(catalog.allows(classic, SUBMIT_EVIDENCE), "Original grant retained");
        check(!catalog.allows(budget, SUBMIT_EVIDENCE), "No cross-type grant");
        long old = catalog.beginRefresh(); long latest = catalog.beginRefresh();
        check(!catalog.allows(classic, SUBMIT_EVIDENCE), "Refresh denies stale actions");
        check(!catalog.publish(old, List.of(a)), "Out-of-order response rejected");
        check(!catalog.publish(latest, List.of(a,a)), "Duplicate typed identity rejected");
        check(!catalog.isFresh(), "Malformed result cannot authorize");
        catalog.invalidate();
        check(catalog.snapshot().isEmpty(), "Identity invalidation clears cache");
        check(!catalog.publish(latest, List.of(a)), "Old identity response rejected");
        check(catalog.publish(catalog.beginRefresh(), List.of(b)), "New identity publishes");
        check(!catalog.allows(classic, SUBMIT_EVIDENCE), "Old identity not accessible");
    }
    private void captureBoundaries() {
        var overflow = new BudgetAttemptCapture();
        rejects(ArithmeticException.class, () -> overflow.sample(10, Map.of(1, Integer.MAX_VALUE), Map.of(1,1)));
        check(overflow.isInvalid(), "Overflow invalidates");
        rejects(IllegalStateException.class, () -> overflow.sample(11, Map.of(), Map.of()));
        var missing = new BudgetAttemptCapture();
        rejects(IllegalArgumentException.class, () -> missing.sample(0, Map.of(), null));
        check(missing.isInvalid(), "Missing worn equipment invalidates");
        var invalidStack = new BudgetAttemptCapture();
        rejects(IllegalArgumentException.class, () -> invalidStack.sample(1, Map.of(1,0), Map.of()));
        check(invalidStack.isInvalid(), "Zero stack invalidates");
        var capture = new BudgetAttemptCapture();
        var first = capture.sample(10, Map.of(1,2), Map.of(1,3));
        var last = capture.sample(11, Map.of(1,5), Map.of());
        check(first.holdings.equals(last.holdings), "Moving gear preserves combined holdings");
        check(last.sequence == 1, "Sequence contiguous"); capture.finish();
        rejects(IllegalStateException.class, () -> capture.sample(12, Map.of(), Map.of()));
        rejects(IllegalStateException.class, capture::finish);
    }
    private void killBoundaries() {
        for (int delta : new int[]{-6,-5,0,5,6}) {
            var tracker = new BudgetKillTracker(new int[]{100}, "Synthetic boss");
            check(!tracker.npcDied(101, 100), "Wrong NPC ignored");
            tracker.chat("Your wrong boss kill count is: 1.", 100);
            if (delta < 0) tracker.chat("Your Synthetic boss kill count is: 3.", 100 + delta);
            check(tracker.npcDied(100, 100), "Correct NPC signal");
            if (delta >= 0) tracker.chat("Your Synthetic boss kill count is: 3.", 100 + delta);
            check(tracker.confirmed() == (Math.abs(delta) <= 5), "Kill signal window: " + delta);
            check(!tracker.npcDied(100, 101), "Duplicate death ignored");
        }
    }
}
