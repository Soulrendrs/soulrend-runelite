package com.soulrend;

import okhttp3.HttpUrl;
import org.junit.Test;
import static org.junit.Assert.*;

public class BudgetPilotRouteTest {
    @Test
    public void captureRouteIsStagingOnlyPostWithoutQuery() {
        String previous = BingoApiClient.site();
        String path = "/api/runelite/v1/lower-the-better/pilots/12/capture";
        try {
            BingoApiClient.useDevSite(BingoApiClient.STAGING_SITE);
            HttpUrl staging = HttpUrl.parse(BingoApiClient.STAGING_SITE + path);
            assertTrue(BingoApiClient.productionRequestAllowed(staging, "POST"));
            String discovery = path.replace("12/capture", "discover");
            assertTrue(BingoApiClient.productionRequestAllowed(
                HttpUrl.parse(BingoApiClient.STAGING_SITE + discovery), "POST"));
            assertFalse(BingoApiClient.productionRequestAllowed(
                HttpUrl.parse(BingoApiClient.STAGING_SITE + discovery + "?character=test"), "POST"));
            assertFalse(BingoApiClient.productionRequestAllowed(staging, "GET"));
            assertFalse(BingoApiClient.productionRequestAllowed(
                HttpUrl.parse(BingoApiClient.STAGING_SITE + path + "?character=test"), "POST"));
            assertFalse(BingoApiClient.productionRequestAllowed(
                HttpUrl.parse(BingoApiClient.STAGING_SITE + path.replace("/12/", "/0/")), "POST"));
            BingoApiClient.useDevSite(BingoApiClient.CANONICAL_SITE);
            assertFalse(BingoApiClient.productionRequestAllowed(
                HttpUrl.parse(BingoApiClient.CANONICAL_SITE + discovery), "POST"));
            assertFalse(BingoApiClient.productionRequestAllowed(
                HttpUrl.parse(BingoApiClient.CANONICAL_SITE + path), "POST"));
            BingoApiClient.useDevSite("https://example.com");
            assertFalse(BingoApiClient.stagingBudgetRequestAllowed(
                HttpUrl.parse("https://example.com" + path), "POST"));
        } finally {
            BingoApiClient.useDevSite(previous);
        }
    }

    @Test
    public void acknowledgementMustMatchAttemptAndBoundary() {
        com.google.gson.JsonObject reply = new com.google.gson.JsonObject();
        reply.addProperty("attempt_id", 71);
        reply.addProperty("attempt_number", 3);
        reply.addProperty("next_sequence", 12);
        reply.addProperty("status", "sealed");
        assertTrue(BudgetPilotController.acknowledges(reply, 71, 3, 12, "sealed"));
        assertFalse(BudgetPilotController.acknowledges(reply, 72, 3, 12, "sealed"));
        assertFalse(BudgetPilotController.acknowledges(reply, 71, 4, 12, "sealed"));
        assertFalse(BudgetPilotController.acknowledges(reply, 71, 3, 13, "sealed"));
        assertFalse(BudgetPilotController.acknowledges(reply, 71, 3, 12, "capturing"));
    }
}
