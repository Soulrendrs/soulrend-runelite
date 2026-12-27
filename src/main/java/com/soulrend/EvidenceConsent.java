package com.soulrend;

/** Consent is versioned and scoped to the authenticated Soulrend device session. */
final class EvidenceConsent {
    // V3: the chatbox, including private messages shown in it, is visible in screenshots.
    static final String KEY = "evidenceConsentV3";

    private EvidenceConsent() {}

    static String marker(String token) {
        return DiskFiles.fingerprint(token);
    }

    /** A new review/withdrawal creates a distinct durable authorization for queued evidence. */
    static String freshMarker(String token) {
        String scope = marker(token);
        return scope.isEmpty() ? "" : scope + ":" + java.util.UUID.randomUUID();
    }

    static boolean permitsPending(String session, String stored, String captured) {
        if (session == null || session.isEmpty() || stored == null) return false;
        // Pre-upgrade queues were bound only to the token. Never revive them after rotation.
        return captured == null ? session.equals(stored) : captured.equals(stored);
    }

    static boolean reviewed(String token, String stored) {
        String expected = marker(token);
        return !expected.isEmpty() && stored != null && (expected.equals(stored)
            || stored.matches(expected + ":[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"));
    }

    static boolean enabled(boolean setting, String token, String stored) {
        return setting && reviewed(token, stored);
    }
}
