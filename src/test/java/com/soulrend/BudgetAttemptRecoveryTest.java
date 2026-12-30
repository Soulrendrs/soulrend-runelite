package com.soulrend;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

/** Staging simulation 2026-12-22: orphaned attempts after a character switch or a client crash. */
public class BudgetAttemptRecoveryTest {
    private final Deque<String> replies = new ConcurrentLinkedDeque<>();
    private final List<String> actions = new ArrayList<>();
    private String previousSite;
    private BingoApiClient api;

    @Before
    public void setUp() {
        previousSite = BingoApiClient.site();
        if (!SoulrendBuild.STAGING_ONLY) BingoApiClient.useDevSite(BingoApiClient.STAGING_SITE);
        OkHttpClient fake = new OkHttpClient.Builder().addInterceptor(chain -> {
            Buffer body = new Buffer();
            chain.request().body().writeTo(body);
            JsonObject sent = new Gson().fromJson(body.readUtf8(), JsonObject.class);
            synchronized (actions) { actions.add(sent.get("action").getAsString()); }
            String reply = replies.poll();
            int code = reply == null ? 500 : 200;
            if (reply != null && reply.startsWith("409:")) { code = 409; reply = reply.substring(4); }
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("OK")
                .body(ResponseBody.create(MediaType.get("application/json"), reply == null ? "{}" : reply)).build();
        }).build();
        api = new BingoApiClient(new Gson(), fake);
        api.configure("token-1");
        api.setCurrentRsn("Zezima Jr");
        api.setAccountHash(42L);
    }

    @After
    public void tearDown() {
        if (!SoulrendBuild.STAGING_ONLY) BingoApiClient.useDevSite(previousSite);
    }

    private static String attempt(int id, int number, int next, String status) {
        return "{\"attempt_id\":" + id + ",\"attempt_number\":" + number + ",\"next_sequence\":" + next
            + ",\"status\":\"" + status + "\",\"provisional_gp\":0,\"ranking_enabled\":false}";
    }

    @Test
    public void abortStillClosesTheAttemptAfterTheCharacterChanges() throws Exception {
        var transport = new BudgetPilotTransport(api, 5);
        api.setCurrentRsn("Someone Else");
        try {
            transport.begin();
            fail("Capture calls must stop after an identity change");
        } catch (java.io.IOException expected) { }
        replies.add(attempt(9, 1, 3, "invalid"));
        transport.abort(9);
        assertEquals(List.of("abort"), actions);
    }

    @Test
    public void abortIsNeverSentForAnotherTokenOrAPausedAccount() {
        var transport = new BudgetPilotTransport(api, 5);
        api.configure("token-2");
        try {
            transport.abort(9);
            fail("A different signed-in account must not close this attempt");
        } catch (java.io.IOException expected) { }
        assertTrue(actions.isEmpty());
    }

    @Test
    public void interruptedAttemptIsClosedAndANewOneStarted() throws Exception {
        replies.add("{\"ranking_enabled\":false,\"prices\":{},\"equipment_split\":true}"); // preview
        replies.add("{\"ranking_enabled\":false}");                                          // activate
        replies.add(attempt(7, 1, 12, "capturing"));                                         // stale attempt
        replies.add("409:{\"error\":\"client_aborted\",\"attempt_id\":7,\"ranking_enabled\":false}"); // abort
        replies.add(attempt(8, 2, 0, "capturing"));                                          // fresh attempt
        var controller = new BudgetPilotController(api, Runnable::run);
        controller.start(new BudgetPilotTransport.PilotChoice(5, "Test · Cow", new int[]{2790}, ""), false);
        assertEquals(List.of("preview", "activate", "begin", "abort", "begin"), actions);
        assertTrue(controller.active());
        assertEquals("Attempt 2 · recording", controller.status());
    }

    @Test
    public void idleAttemptExpiredByTheServerIsFollowedByANewStart() throws Exception {
        replies.add("{\"ranking_enabled\":false,\"prices\":{},\"equipment_split\":true}");
        replies.add("{\"ranking_enabled\":false}");
        replies.add("409:{\"error\":\"capture_expired\",\"attempt_id\":7,\"ranking_enabled\":false}");
        replies.add(attempt(8, 2, 0, "capturing"));
        var controller = new BudgetPilotController(api, Runnable::run);
        controller.start(new BudgetPilotTransport.PilotChoice(5, "Test · Cow", new int[]{2790}, ""), false);
        assertEquals(List.of("preview", "activate", "begin", "begin"), actions);
        assertEquals("Attempt 2 · recording", controller.status());
    }

    @Test
    public void secondStaleReplyStillFailsClosed() throws Exception {
        replies.add("{\"ranking_enabled\":false,\"prices\":{},\"equipment_split\":true}");
        replies.add("{\"ranking_enabled\":false}");
        replies.add(attempt(7, 1, 12, "capturing"));
        replies.add(attempt(7, 1, 12, "invalid"));
        replies.add(attempt(7, 1, 12, "capturing"));
        replies.add(attempt(7, 1, 12, "invalid"));
        var controller = new BudgetPilotController(api, Runnable::run);
        controller.start(new BudgetPilotTransport.PilotChoice(5, "Test · Cow", new int[]{2790}, ""), false);
        assertFalse(controller.active());
        assertEquals("Existing capture cannot be resumed", controller.status());
        assertEquals(List.of("preview", "activate", "begin", "abort", "begin", "abort"), actions);
    }
}
