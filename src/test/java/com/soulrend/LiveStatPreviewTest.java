package com.soulrend;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class LiveStatPreviewTest {
    @Test public void samplesUseAbsoluteTotalsAndOnlyAuthorizedFreshMetrics() {
        var gains = new SessionGains();
        gains.skill("Reader", "token-a", "Mining", 1000);
        gains.skill("Reader", "token-a", "Mining", 1250);
        gains.skill("Reader", "token-a", "Fishing", 9000);
        long now = System.currentTimeMillis();
        var samples = gains.liveSamples("Reader", "token-a", List.of("skill_xp:mining"), now);
        assertEquals(1, samples.size());
        assertEquals(Long.valueOf(1250), samples.get("skill_xp:mining").get("total"));
        assertTrue(gains.liveSamples("Other", "token-a", List.of("skill_xp:mining"), now).isEmpty());
        assertTrue(gains.liveSamples("Reader", "token-b", List.of("skill_xp:mining"), now).isEmpty());
        assertTrue(gains.liveSamples("Reader", "token-a", List.of("skill_xp:mining"), now + 300_000).isEmpty());
        gains.reset();
        assertTrue(gains.liveSamples("Reader", "token-a", List.of("skill_xp:mining"), now).isEmpty());
    }

    @Test public void previewRouteRequiresPostAndExactlyOneCharacter() {
        org.junit.Assume.assumeFalse("Release-origin test; the staging build refuses this origin", SoulrendBuild.STAGING_ONLY);
        String base = BingoApiClient.CANONICAL_SITE + "/api/runelite/v1/events/42/live-stats";
        assertTrue(BingoApiClient.productionRequestAllowed(okhttp3.HttpUrl.parse(base + "?character=Reader"), "POST"));
        assertFalse(BingoApiClient.productionRequestAllowed(okhttp3.HttpUrl.parse(base + "?character=Reader"), "GET"));
        assertFalse(BingoApiClient.productionRequestAllowed(okhttp3.HttpUrl.parse(base), "POST"));
        assertFalse(BingoApiClient.productionRequestAllowed(okhttp3.HttpUrl.parse(base + "?character=Reader&character=Other"), "POST"));
    }
}
