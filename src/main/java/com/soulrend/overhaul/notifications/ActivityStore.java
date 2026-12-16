package com.soulrend.overhaul.notifications;

import com.soulrend.overhaul.EventKey;
import java.util.*;

/** In-memory, bounded, generation-scoped presentation store. No transport or evidence ownership. */
public final class ActivityStore {
    public static final int HISTORY_LIMIT = 128, QUEUE_LIMIT = 8, DEDUP_LIMIT = 4096;
    public static final class Scope { private Scope() {} }
    public enum Delivery { ACCEPTED, DUPLICATE, STALE, NEED_BASELINE, SATURATED, DISABLED }
    private static final class Identity {
        final EventKey event;
        final String id;
        Identity(EventKey event, String id) { this.event = event; this.id = id; }
        @Override public boolean equals(Object other) {
            if (!(other instanceof Identity)) return false;
            Identity key = (Identity) other;
            return event.equals(key.event) && id.equals(key.id);
        }
        @Override public int hashCode() { return Objects.hash(event, id); }
    }

    private Scope scope;
    private boolean ready, enabled, competitionFeedback, saturated;
    private final Set<Identity> seen = new HashSet<>();
    private final Map<Identity, EventActivity> latest = new HashMap<>();
    private final Deque<EventActivity> history = new ArrayDeque<>();
    private final Deque<EventActivity> queue = new ArrayDeque<>();

    /** Call on every site, account or character change; never pass a bearer token. */
    public synchronized Scope reset(boolean enabled, boolean competitionFeedback) {
        clear();
        this.enabled = enabled;
        this.competitionFeedback = competitionFeedback;
        scope = new Scope();
        return scope;
    }

    /** Invalidate outstanding fetches. Reconnect data is history, never a new alert. */
    public synchronized Scope reconnect(Scope expected) {
        if (expected == null || expected != scope) return null;
        return reset(enabled, competitionFeedback);
    }

    public synchronized void close() {
        clear();
        scope = null;
        enabled = false;
        competitionFeedback = false;
    }

    private void clear() {
        ready = false;
        saturated = false;
        seen.clear();
        latest.clear();
        history.clear();
        queue.clear();
    }

    /**
     * Initial authorized snapshot in oldest-first order. The adapter must supply a complete
     * replay boundary and stable occurrence IDs before delivering subsequent deltas.
     * Baseline is deliberately silent. Never call this with raw socket messages.
     */
    public synchronized Delivery baseline(Scope expected, List<EventActivity> records) {
        if (expected == null || expected != scope) return Delivery.STALE;
        if (!enabled) return Delivery.DISABLED;
        Objects.requireNonNull(records);
        if (ready) return Delivery.DUPLICATE;
        if (records.size() > DEDUP_LIMIT) {
            saturated = true;
            return Delivery.SATURATED;
        }
        for (EventActivity a : records) {
            Objects.requireNonNull(a);
        }
        if (saturated) return Delivery.SATURATED;
        for (EventActivity a : records) {
            if (permitted(a) && seen.add(new Identity(a.event, a.id))) remember(a);
        }
        ready = true;
        return Delivery.ACCEPTED;
    }

    /** Deltas are ordered by the adapter; raw local observations may not assert achievements. */
    public synchronized Delivery accept(Scope expected, EventActivity a) {
        if (expected == null || expected != scope) return Delivery.STALE;
        if (!enabled) return Delivery.DISABLED;
        if (!ready) return saturated ? Delivery.SATURATED : Delivery.NEED_BASELINE;
        Objects.requireNonNull(a);
        if (!permitted(a)) return Delivery.DISABLED;
        Identity key = new Identity(a.event, a.id);
        if (seen.contains(key)) return Delivery.DUPLICATE;
        if (saturated || seen.size() >= DEDUP_LIMIT) {
            saturated = true;
            queue.clear(); // fail silent; never evict a dedup key and replay old celebrations
            return Delivery.SATURATED;
        }
        seen.add(key);
        remember(a);
        if (a.status == EventActivity.Status.INVALIDATED || a.status == EventActivity.Status.REJECTED) {
            queue.removeIf(old -> sameSubject(old, a));
        }
        if (a.status == EventActivity.Status.LOCAL_PENDING || a.status == EventActivity.Status.UPLOADED)
            return Delivery.ACCEPTED; // visible in activity only
        if (a.kind == EventActivity.Kind.OBJECTIVE_PROGRESS) {
            queue.removeIf(old -> old.kind == a.kind && sameSubject(old, a));
        } else if (a.kind == EventActivity.Kind.OBJECTIVE_COMPLETED) {
            queue.removeIf(old -> old.kind == EventActivity.Kind.OBJECTIVE_PROGRESS && sameSubject(old, a));
        }
        if (queue.size() == QUEUE_LIMIT) {
            EventActivity ordinary = null;
            for (EventActivity old : queue) {
                if (!old.achievement()) { ordinary = old; break; }
            }
            if (ordinary != null) queue.remove(ordinary);
            else if (!a.achievement()) return Delivery.ACCEPTED;
            else queue.removeFirst();
        }
        queue.addLast(a);
        return Delivery.ACCEPTED;
    }

    private boolean permitted(EventActivity a) {
        // Unknown types and competitions remain dark unless coordinator explicitly enables them.
        return EventKey.CLASSIC_BINGO.equals(a.event.type())
                || competitionFeedback && EventKey.LOWER_THE_BETTER.equals(a.event.type());
    }

    private static boolean sameSubject(EventActivity a, EventActivity b) {
        return a.event.equals(b.event) && a.subject.equals(b.subject);
    }

    private void remember(EventActivity a) {
        latest.put(new Identity(a.event, a.subject), a);
        if (history.size() == HISTORY_LIMIT) history.removeLast();
        history.addFirst(a);
    }

    /** Recheck before every visible frame or sound; a superseded card fails closed. */
    public synchronized boolean isCurrent(Scope expected, EventActivity activity) {
        return expected != null && expected == scope && ready && !saturated && activity != null
                && latest.get(new Identity(activity.event, activity.subject)) == activity;
    }

    public synchronized EventActivity poll(Scope expected) {
        if (expected == null || expected != scope || !ready || saturated) return null;
        while (!queue.isEmpty()) {
            EventActivity next = queue.removeFirst();
            if (isCurrent(expected, next)) return next;
        }
        return null;
    }

    public synchronized List<EventActivity> snapshot(Scope expected) {
        return expected != null && expected == scope && ready
                ? Collections.unmodifiableList(new ArrayList<>(history)) : Collections.emptyList();
    }

    public synchronized boolean saturated(Scope expected) {
        return expected != null && expected == scope && saturated;
    }
}
