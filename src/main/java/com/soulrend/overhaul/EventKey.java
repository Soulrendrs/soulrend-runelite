package com.soulrend.overhaul;

import java.util.Objects;

/** Stable identity; IDs are scoped to event type, not globally unique. */
public final class EventKey {
    public static final String CLASSIC_BINGO = "classic_bingo";
    public static final String LOWER_THE_BETTER = "lower_the_better";
    private final String type;
    private final long id;

    public EventKey(String type, long id) {
        if (type == null || !type.matches("[a-z][a-z0-9_]{0,63}") || id <= 0)
            throw new IllegalArgumentException("Invalid event key");
        this.type = type;
        this.id = id;
    }

    /**
     * V1 clients still dispatch by the legacy wire type. The website's
     * canonical namespace for Classic Bingo is "bingo", not "classic_bingo".
     * Do not change equality or the wire type used by existing actions.
     */
    public String canonicalKey() {
        return (CLASSIC_BINGO.equals(type) ? "bingo" : type) + ":" + id;
    }

    /** Validate the optional negotiated identity; absence supports older servers. */
    public static EventKey fromWire(String type, long id, String canonicalKey) {
        EventKey key = new EventKey(type, id);
        // "bingo" is reserved for the canonical namespace, not a v1 wire type.
        // This prevents an unknown row impersonating a Classic event.
        if ("bingo".equals(type) || canonicalKey != null && !key.canonicalKey().equals(canonicalKey))
            throw new IllegalArgumentException("Conflicting event identity");
        return key;
    }

    public String type() { return type; }
    public long id() { return id; }
    public boolean knownType() { return CLASSIC_BINGO.equals(type) || LOWER_THE_BETTER.equals(type); }

    @Override public boolean equals(Object other) {
        if (!(other instanceof EventKey)) return false;
        EventKey key = (EventKey) other;
        return id == key.id && type.equals(key.type);
    }
    @Override public int hashCode() { return Objects.hash(type, id); }
    @Override public String toString() { return type + ":" + id; }
}
