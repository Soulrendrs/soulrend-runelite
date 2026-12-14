package com.soulrend;

import org.junit.Test;
import static org.junit.Assert.*;
import net.runelite.api.gameval.ItemID;

public class DuplicateReviewTest {
    @Test public void delayedSourceExactItemAndAmbiguity() {
        var h = new DuplicateHints();
        h.npc("Reader", "token-a", 11, "Hobgoblin");
        var candidate = h.inferCandidate("Reader", "token-a", 10, false);
        assertNotNull(candidate);
        assertTrue(candidate.matches(ItemID.CHAMPIONS_CHALLENGE_HOBGOBLIN, "Other label"));
        assertFalse(candidate.matches(ItemID.CHAMPIONS_CHALLENGE_GOBLIN, "Other label"));
        h.npc("Reader", "token-a", 11, "Goblin");
        assertNull(h.inferCandidate("Reader", "token-a", 10, false));
        h.clear();
        h.event("Reader", "token-a", 20, "Chambers of Xeric");
        candidate = h.inferCandidate("Reader", "token-a", 20, true);
        assertEquals("event", candidate.source);
        assertTrue(candidate.matches(1, "Olmlet"));
        assertFalse(candidate.matches(1, "Not Olmlet"));
        h.skill("Reader", "token-a", 20, "Mining");
        assertNull(h.inferCandidate("Reader", "token-a", 20, true));
    }
    @Test public void olderServersCannotReceiveInferredCaptureAsOrdinaryDrop() {
        org.junit.Assume.assumeFalse("Release-origin test; the staging build refuses this origin", SoulrendBuild.STAGING_ONLY);
        String base = BingoApiClient.CANONICAL_SITE + "/api/runelite/v1/events/42/inferred-evidence";
        assertTrue(BingoApiClient.productionRequestAllowed(okhttp3.HttpUrl.parse(base + "?character=Reader"), "POST"));
        assertFalse(BingoApiClient.productionRequestAllowed(okhttp3.HttpUrl.parse(base + "?character=Reader"), "GET"));
        assertFalse(BingoApiClient.productionRequestAllowed(okhttp3.HttpUrl.parse(base), "POST"));
    }
}
