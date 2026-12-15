package com.soulrend;

import okhttp3.HttpUrl;
import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Phase 2A must never send inherited Anvil event/proof paths to production. */
public class RuneLiteAuthRouteGateTest
{
    @Test
    public void firstPartyDeviceAndSessionRoutesAreAllowed()
    {
        org.junit.Assume.assumeFalse("Release-origin test; the staging build refuses this origin", SoulrendBuild.STAGING_ONLY);
        assertTrue(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/api/runelite/v1/device/start")));
        assertTrue(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/api/runelite/v1/device/poll")));
        assertTrue(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/api/runelite/v1/session/revoke")));
        assertTrue(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/api/runelite/v1/me")));
    }

    @Test
    public void inheritedUnimplementedProductionRoutesAreBlocked()
    {
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/api/plugin/config")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/api/plugin/auth/start")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/api/events/3/submissions")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/c/clan/api/upload")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/api/plugin/push/ticket")));
    }

    @Test
    public void onlyExactPublicObjectiveArtworkRoutesAreAllowed()
    {
        org.junit.Assume.assumeFalse("Release-origin test; the staging build refuses this origin", SoulrendBuild.STAGING_ONLY);
        assertTrue(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/runescape-assets/npc-icon/655/")));
        assertTrue(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/static/runelite-items/526.png")));
        assertTrue(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/static/wom-metrics/attack.png")));
        assertTrue(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/runescape-assets/item-icon/34719/")));
        assertTrue(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/runescape-assets/metric-icon/new_boss/")));
        assertTrue(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/runescape-assets/objective-icon/all/526-532/2/")));
        assertFalse(BingoApiClient.productionRequestAllowed(HttpUrl.parse("https://soulrend.events/runescape-assets/objective-icon/all/526-532/2/"), "POST"));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/runescape-assets/objective-icon/loot/none/0/?extra=1")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://other.example/runescape-assets/objective-icon/loot/none/0/")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/runescape-assets/metric-icon/new_boss/?other=1")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/runescape-assets/metric-icon/new_boss/extra")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://other.example/runescape-assets/metric-icon/new_boss/")));
        assertFalse(BingoApiClient.productionRequestAllowed(HttpUrl.parse("https://soulrend.events/runescape-assets/metric-icon/new_boss/"), "POST"));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/runescape-assets/npc-icon/655/extra")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/static/private.png")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events/runescape-assets/npc-icon/655/?extra=1")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("http://soulrend.events/runescape-assets/npc-icon/655/")));
    }

    @Test
    public void onlyReviewedProductionPathsAndMethodsAreAllowed()
    {
        org.junit.Assume.assumeFalse("Release-origin test; the staging build refuses this origin", SoulrendBuild.STAGING_ONLY);
        String base = "https://soulrend.events/api/runelite/v1/";
        assertTrue(BingoApiClient.productionRequestAllowed(HttpUrl.parse(base + "events/12/evidence"), "POST"));
        assertTrue(BingoApiClient.productionRequestAllowed(HttpUrl.parse(base + "events/12/board?view=completions"), "GET"));
        assertFalse(BingoApiClient.productionRequestAllowed(HttpUrl.parse(base + "events/12/board"), "POST"));
        assertFalse(BingoApiClient.productionRequestAllowed(HttpUrl.parse(base + "device/start"), "GET"));
        assertFalse(BingoApiClient.productionRequestAllowed(HttpUrl.parse(base + "unknown"), "POST"));
        assertFalse(BingoApiClient.productionRequestAllowed(HttpUrl.parse(base + "events/12/evidence"), "DELETE"));
        assertFalse(BingoApiClient.productionRequestAllowed(HttpUrl.parse(base + "events/12/evidence/extra"), "GET"));
    }

    @Test
    public void nativeSocketUsesOnlyFixedOriginAndExistingBearer() {
        org.junit.Assume.assumeFalse("Release-origin test; the staging build refuses this origin", SoulrendBuild.STAGING_ONLY);
        String token = "srp_" + "a".repeat(43);
        var request = BingoApiClient.soulrendLiveRequest(token, "Bingo reader");
        org.junit.Assert.assertNotNull(request);
        org.junit.Assert.assertEquals("https://soulrend.events/api/runelite/v1/live", request.url().toString());
        org.junit.Assert.assertEquals("https://soulrend.events", request.header("Origin"));
        org.junit.Assert.assertEquals("Bearer " + token, request.header("Authorization"));
        org.junit.Assert.assertEquals("Bingo reader", request.header("X-Soulrend-Character"));
        assertTrue(BingoApiClient.productionRequestAllowed(request.url(), "GET"));
        assertFalse(BingoApiClient.productionRequestAllowed(request.url(), "POST"));
        assertFalse(BingoApiClient.productionRequestAllowed(HttpUrl.parse(request.url() + "?token=x"), "GET"));
        org.junit.Assert.assertNull(BingoApiClient.soulrendLiveRequest("bad-token", "Bingo reader"));
        org.junit.Assert.assertNull(BingoApiClient.soulrendLiveRequest(token, "bad\ncharacter"));
    }

    @Test
    public void rejectsNonProductionOrigins()
    {
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("http://127.0.0.1:8080/api/plugin/config")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://evil.example/api/runelite/v1/me")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("http://soulrend.events/api/runelite/v1/me")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://soulrend.events:8443/api/runelite/v1/me")));
        assertFalse(BingoApiClient.productionRouteAllowed(HttpUrl.parse("https://user@soulrend.events/api/runelite/v1/me")));
        assertTrue(BingoApiClient.allowedOrigin(HttpUrl.parse("http://127.0.0.1:8080/test"), HttpUrl.parse("http://127.0.0.1:8080")));
    }
}
