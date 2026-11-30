package com.soulrend;

import org.junit.Test;
import static org.junit.Assert.*;

public class EvidenceConsentTest {
    @Test public void defaultsAndExistingSettingsFailClosedWithoutConsent() {
        assertFalse(new SoulrendConfig() {}.automaticEvidence());
        assertFalse(EvidenceConsent.enabled(true, "old-token", null));
        assertFalse(EvidenceConsent.enabled(true, "old-token", ""));
    }

    @Test public void explicitChoiceIsScopedAndRevocable() {
        String marker = EvidenceConsent.marker("token-a");
        assertTrue(EvidenceConsent.reviewed("token-a", marker));
        assertTrue(EvidenceConsent.enabled(true, "token-a", marker));
        assertFalse(EvidenceConsent.enabled(false, "token-a", marker));
        assertFalse(EvidenceConsent.enabled(true, "token-b", marker));
        assertFalse(EvidenceConsent.enabled(true, "", marker));
        assertFalse(EvidenceConsent.enabled(true, null, null));
        assertNotEquals("token-a", marker);
    }

    @Test public void withdrawnConsentCannotReviveEarlierQueueOnReenable() {
        String token = "token-a";
        String session = EvidenceConsent.marker(token);
        String first = EvidenceConsent.freshMarker(token);
        String next = EvidenceConsent.freshMarker(token);
        assertNotEquals(first, next);
        assertTrue(EvidenceConsent.enabled(true, token, first));
        assertTrue(EvidenceConsent.enabled(true, token, next));
        assertFalse(EvidenceConsent.enabled(true, "token-b", next));
        assertTrue(EvidenceConsent.permitsPending(session, session, null));
        assertTrue(EvidenceConsent.permitsPending(session, first, first));
        assertFalse(EvidenceConsent.permitsPending(session, next, first));
        assertFalse(EvidenceConsent.permitsPending(session, next, null));
        assertFalse(EvidenceConsent.permitsPending(session, null, first));
    }
}
