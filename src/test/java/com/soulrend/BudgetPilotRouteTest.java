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
}
