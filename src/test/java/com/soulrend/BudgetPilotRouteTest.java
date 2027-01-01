package com.soulrend;

import okhttp3.HttpUrl;
import org.junit.Test;
import static org.junit.Assert.*;

public class BudgetPilotRouteTest {
    @Test
    public void eventRoutesAllowOnlyTheirExactRequestsOnTheSignedInSite() {
        String site = BingoApiClient.site(), pilots = "/api/runelite/v1/lower-the-better/pilots/", hunts = "/api/runelite/v1/hunts/";
        for (String path : new String[]{pilots + "12/capture", pilots + "discover", "/api/runelite/v1/lower-the-better/attempts/71/killcam",
                "/api/runelite/v1/events/4/captures/0f0e0d0c-1111-4222-8333-444455556666/killcam",
                hunts + "rounds/3/find", hunts + "rounds/3/state", hunts + "rounds/3/guesses",
                hunts + "rounds/3/ready", hunts + "rounds/3/spot"}) {
            assertTrue(path, allowed(site + path, "POST"));
            assertFalse(path, allowed(site + path, "GET"));
            assertFalse(path, allowed(site + path + "?character=test", "POST"));
            assertFalse(path, allowed("https://example.com" + path, "POST"));
        }
        assertTrue(allowed(site + pilots + "12/capture?filming=1", "POST"));
        assertFalse(allowed(site + pilots + "discover?filming=1", "POST"));
        assertTrue(allowed(site + hunts + "current?character=test&known=a", "GET"));
        assertTrue(allowed(site + hunts + "current?character=test&here=1", "GET"));
        assertTrue(allowed(site + hunts + "rounds/3/pictures/4?character=test", "GET"));
        assertFalse(allowed(site + hunts + "rounds/3/pictures/4?character=test&step=5", "GET"));
        assertFalse(allowed(site + hunts + "current?position=1", "GET"));
        assertFalse(allowed(site + pilots + "0/capture", "POST"));
        assertFalse(allowed(site + hunts + "rounds/3/positions", "POST"));
        assertFalse(allowed(site + "/api/runelite/v1/lower-the-better/attempts/0/killcam", "POST"));
    }

    private static boolean allowed(String url, String method) {
        return BingoApiClient.productionRequestAllowed(HttpUrl.parse(url), method);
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
