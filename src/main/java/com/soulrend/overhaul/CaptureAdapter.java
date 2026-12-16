package com.soulrend.overhaul;

/** Minimal lifecycle boundary. Capture-specific initiation and consent stay in the adapter. */
public interface CaptureAdapter {
    String eventType();
    boolean active();

    /** Immediately invalidate capture on identity change/shutdown; any cleanup I/O is off-thread. */
    void abort();
}
