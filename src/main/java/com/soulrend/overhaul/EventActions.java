package com.soulrend.overhaul;

import java.util.function.Consumer;

/** Credential-free UI actions; implementations re-check current identity and capability. */
public interface EventActions {
    enum Outcome { SUCCESS, UNAVAILABLE, UNAUTHORIZED, PAUSED, RATE_LIMITED, OFFLINE, UNSUPPORTED }

    /** Local navigation on EDT; does not start capture or grant access. */
    void open(EventKey key);

    /** Explicit registration click on EDT; returns immediately, callback runs on EDT. */
    void requestRegistration(EventKey key, Consumer<Outcome> callback);
}
