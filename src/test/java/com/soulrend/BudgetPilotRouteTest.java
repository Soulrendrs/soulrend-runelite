package com.soulrend;

import okhttp3.HttpUrl;
import org.junit.Test;
import static org.junit.Assert.*;

public class BudgetPilotRouteTest {
    @Test
    public void captureRouteIsStagingOnlyPostWithoutQuery() {
        org.junit.Assume.assumeFalse("Release-origin test; the staging build refuses this origin", SoulrendBuild.STAGING_ONLY);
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
    @Test
    public void rejectsCoercedAndMalformedAcknowledgements() {
        for (String field : new String[] {"attempt_id", "attempt_number", "next_sequence"}) {
            for (String bad : new String[] {"null", "true", "\"1\"", "1.5", "1.0", "1e0", "-1", "4294967297", "9223372036854775808", "[]", "{}"}) {
                com.google.gson.JsonObject reply = new com.google.gson.JsonParser().parse(
                    "{\"attempt_id\":1,\"attempt_number\":1,\"next_sequence\":1,\"status\":\"capturing\"}").getAsJsonObject();
                reply.add(field, new com.google.gson.JsonParser().parse(bad));
                assertFalse(field + ": " + bad, BudgetPilotController.acknowledges(reply, 1, 1, 1, "capturing"));
                reply.remove(field);
                assertFalse(BudgetPilotController.acknowledges(reply, 1, 1, 1, "capturing"));
            }
        }
        assertFalse(BudgetPilotController.acknowledges(null, 1, 1, 1, "capturing"));
        com.google.gson.JsonObject reply = new com.google.gson.JsonObject();
        reply.addProperty("attempt_id", 1);
        reply.addProperty("attempt_number", 1);
        reply.addProperty("next_sequence", 0);
        reply.addProperty("status", "capturing");
        assertTrue(BudgetPilotController.acknowledges(reply, 1, 1, 0, "capturing"));
        reply.addProperty("status", true);
        assertFalse(BudgetPilotController.acknowledges(reply, 1, 1, 0, "true"));
    }

    @Test
    public void rejectsMalformedValuation() {
        for (String bad : new String[] {"-1", "1.5", "1e0", "\"100\"", "null", "true", "9223372036854775808"}) {
            com.google.gson.JsonObject reply = new com.google.gson.JsonObject();
            reply.add("gp", new com.google.gson.JsonParser().parse(bad));
            try {
                BudgetPilotController.nonNegativeLong(reply, "gp");
                fail("Accepted " + bad);
            } catch (IllegalArgumentException expected) {
                // Invalid wire value.
            }
        }
        com.google.gson.JsonObject reply = new com.google.gson.JsonObject();
        reply.addProperty("gp", 0);
        assertEquals(0L, BudgetPilotController.nonNegativeLong(reply, "gp"));
        reply.addProperty("gp", Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, BudgetPilotController.nonNegativeLong(reply, "gp"));
    }
}
