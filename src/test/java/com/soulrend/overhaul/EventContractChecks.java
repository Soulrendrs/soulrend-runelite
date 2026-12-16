package com.soulrend.overhaul;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static com.soulrend.overhaul.EventDescriptor.Capability.*;
import static com.soulrend.overhaul.EventDescriptor.Phase.*;
import static com.soulrend.overhaul.EventDescriptor.Registration.*;
import static com.soulrend.overhaul.EventDescriptor.Eligibility.ELIGIBLE;
import static com.soulrend.overhaul.EventDescriptor.Eligibility.INELIGIBLE;

/** Dependency-free checks, also called from the JUnit suite. */
public final class EventContractChecks {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        run();
        System.out.println("Event contract checks passed (26 assertions)");
    }
    public static void run() {
        EventKey bingo = new EventKey(EventKey.CLASSIC_BINGO, 7);
        EventKey budget = new EventKey(EventKey.LOWER_THE_BETTER, 7);
        check(!bingo.equals(budget), "types must scope IDs");
        check(bingo.equals(new EventKey(EventKey.CLASSIC_BINGO, 7)), "value equality");
        try { new EventKey("bad/type", 7); throw new AssertionError("invalid type accepted"); }
        catch (IllegalArgumentException expected) { }
        try { new EventKey(EventKey.CLASSIC_BINGO, 0); throw new AssertionError("zero ID accepted"); }
        catch (IllegalArgumentException expected) { }
        EventDescriptor classic = new EventDescriptor(bingo, "Classic", ACTIVE, ACCEPTED, ELIGIBLE, Set.of(VIEW_BOARD, SUBMIT_EVIDENCE, RECORD_ATTEMPT));
        EventDescriptor ltb = new EventDescriptor(budget, "Budget", ACTIVE, ACCEPTED, ELIGIBLE, Set.of(RECORD_ATTEMPT, SUBMIT_EVIDENCE));
        check(classic.allows(SUBMIT_EVIDENCE), "existing evidence grant");
        check(!classic.allows(RECORD_ATTEMPT), "no cross-type capture");
        check(ltb.allows(RECORD_ATTEMPT), "explicit attempt grant");
        check(!ltb.allows(SUBMIT_EVIDENCE), "no bingo transport for budget");
        EventDescriptor unknown = new EventDescriptor(new EventKey("future_event", 7), "Future", ACTIVE, ACCEPTED, ELIGIBLE, Set.of(VIEW_DETAILS, RECORD_ATTEMPT));
        check(!unknown.allows(VIEW_DETAILS), "unknown type uses generic presentation only");
        check(!unknown.allows(RECORD_ATTEMPT), "unknown capture denied");
        EventDescriptor registration = new EventDescriptor(bingo, "Future", UPCOMING, OPEN, ELIGIBLE, Set.of(REQUEST_REGISTRATION));
        check(registration.allows(REQUEST_REGISTRATION), "registration explicitly open");
        check(!new EventDescriptor(bingo, "Future", UPCOMING, OPEN, INELIGIBLE, Set.of(REQUEST_REGISTRATION)).allows(REQUEST_REGISTRATION), "character gate");
        check(!new EventDescriptor(budget, "Done", COMPLETED, ACCEPTED, ELIGIBLE, Set.of(RECORD_ATTEMPT)).allows(RECORD_ATTEMPT), "completed capture denied");
        EventCatalog catalog = new EventCatalog();
        check(!catalog.publish(0, List.of(classic)), "unsolicited snapshot denied");
        long old = catalog.beginRefresh();
        long current = catalog.beginRefresh();
        check(!catalog.publish(old, List.of(classic)), "out of order result");
        check(!catalog.publish(current, List.of(classic, classic)), "duplicate identity");
        List<EventDescriptor> mutable = new ArrayList<>(List.of(classic, ltb));
        check(catalog.publish(current, mutable), "valid result");
        mutable.clear();
        check(catalog.snapshot().size() == 2 && catalog.allows(bingo, SUBMIT_EVIDENCE), "immutable snapshot and action gate");
        long pending = catalog.beginRefresh();
        check(!catalog.allows(bingo, SUBMIT_EVIDENCE), "stale actions disabled");
        catalog.invalidate();
        check(!catalog.publish(pending, List.of(classic)), "old identity result rejected");
        check(catalog.snapshot().isEmpty() && !catalog.isFresh(), "identity reset");
        EventRenderer.Factory factory = new EventRenderer.Factory() {
            public String eventType() { return EventKey.CLASSIC_BINGO; }
            public EventRenderer create(EventDescriptor descriptor, EventActions actions) { throw new AssertionError("lookup must not create UI"); }
        };
        EventRendererRegistry registry = new EventRendererRegistry(List.of(factory));
        EventDescriptor viewable = new EventDescriptor(bingo, "Classic", ACTIVE, ACCEPTED, ELIGIBLE, Set.of(VIEW_DETAILS));
        check(registry.find(viewable).orElseThrow() == factory, "exact renderer match");
        check(registry.find(ltb).isEmpty(), "no cross-type renderer");
        check(registry.find(unknown).isEmpty(), "unknown type uses fallback");
        check(registry.find(classic).isEmpty(), "missing view grant");
        try { new EventRendererRegistry(List.of(factory, factory)); throw new AssertionError("duplicate renderer accepted"); }
        catch (IllegalArgumentException expected) { }
    }
}
