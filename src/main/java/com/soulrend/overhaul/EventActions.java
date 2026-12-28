package com.soulrend.overhaul;

/** Credential-free UI actions; implementations re-check current identity and capability. */
public interface EventActions {
    /** Local navigation on EDT; does not start capture or grant access. */
    void open(EventKey key);
}
