package com.soulrend.overhaul;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Thread-safe snapshot store. Owner must invalidate before changing site, session or character. */
public final class EventCatalog {
    private long generation;
    private List<EventDescriptor> events = List.of();
    private boolean fresh;
    private boolean pending;

    /** Start a refresh; invalidate previous in-flight reads and mark cached data stale. */
    public synchronized long beginRefresh() { fresh = false; pending = true; return ++generation; }

    /** Clear all cached data and invalidate outstanding reads on an identity change or shutdown. */
    public synchronized void invalidate() { ++generation; events = List.of(); fresh = false; pending = false; }

    /** Publish only the latest read. Duplicate typed identities invalidate the response. */
    public synchronized boolean publish(long ticket, List<EventDescriptor> rows) {
        if (ticket != generation || !pending) return false;
        List<EventDescriptor> copy = List.copyOf(rows);
        Set<EventKey> keys = new HashSet<>();
        for (EventDescriptor row : copy) if (!keys.add(row.key())) return false;
        events = copy;
        fresh = true;
        pending = false;
        return true;
    }

    public synchronized List<EventDescriptor> snapshot() { return events; }
    public synchronized boolean isFresh() { return fresh; }

    /** Re-check immediately before dispatch; never authorize using stale cached rows. */
    public synchronized boolean allows(EventKey key, EventDescriptor.Capability action) {
        return fresh && events.stream().anyMatch(row -> row.key().equals(key) && row.allows(action));
    }
}
