package com.soulrend;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.function.Supplier;
import net.runelite.api.Client;
import net.runelite.api.Hitsplat;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.PlayerComposition;
import net.runelite.api.WorldType;
import net.runelite.api.WorldView;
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

/** Attempts that record themselves: what starts one, what ends it, and what a crash or a bad connection leaves. */
public class BudgetAttemptRecoveryTest {
    private final Deque<String> replies = new ConcurrentLinkedDeque<>();
    private final List<String> actions = new ArrayList<>();
    private boolean live;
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
            synchronized (actions) {
                actions.add(sent.get("action").getAsString() + (sent.has("reason") && live ? " " + sent.get("reason").getAsString() : "")
                    + (sent.has("free_to_play") ? " free" : ""));
            }
            if (!website) throw new java.io.IOException("offline");
            String reply = replies.poll();
            if (reply == null && live) reply = answer(sent);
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
            transport.begin(false);
            fail("Capture calls must stop after an identity change");
        } catch (java.io.IOException expected) { }
        replies.add(attempt(9, 1, 3, "invalid"));
        transport.abort(9, "hop");
        assertEquals(List.of("abort"), actions);
    }

    @Test
    public void abortIsNeverSentForAnotherTokenOrAPausedAccount() {
        var transport = new BudgetPilotTransport(api, 5);
        api.configure("token-2");
        try {
            transport.abort(9, "hop");
            fail("A different signed-in account must not close this attempt");
        } catch (java.io.IOException expected) { }
        assertTrue(actions.isEmpty());
    }

    // A small game --------------------------------------------------------------------------------------
    private static final int BOSS = 2790;
    private static final Hitsplat MINE = fake(Hitsplat.class, Map.of("isMine", () -> true)),
        THEIRS = fake(Hitsplat.class, Map.of("isMine", () -> false));
    private final List<NPC> npcs = new ArrayList<>();
    private int tick = 100;
    private Integer bag = 385;
    private boolean geared, freeWorld, recording = true, website = true;
    private final PlayerComposition outfit = fake(PlayerComposition.class, Map.of("getEquipmentId", () -> geared ? 4151 : -1));
    private final Player me = fake(Player.class, Map.of("getPlayerComposition", () -> outfit));
    private final ItemContainer inventory = fake(ItemContainer.class, Map.of("getItems", () -> new Item[]{new Item(bag, 1)}));
    private final Client client = fake(Client.class, Map.of(
        "getLocalPlayer", () -> me, "getTickCount", () -> tick,
        // The worn container is null, as it is for someone who has worn nothing since logging in.
        "getItemContainer", new Supplier<>() {
            private int calls;
            @Override public Object get() { return calls++ % 3 == 1 && bag != null ? inventory : null; }
        },
        "getWorldType", () -> freeWorld ? EnumSet.noneOf(WorldType.class) : EnumSet.of(WorldType.MEMBERS),
        "getItemDefinition", () -> fake(ItemComposition.class, Map.of("getName", () -> "Shark", "getNote", () -> -1, "isMembers", () -> true)),
        "getTopLevelWorldView", () -> fake(WorldView.class, Map.of("npcs", () -> fake(IndexedObjectSet.class, Map.of("iterator", npcs::iterator))))));
    private final List<String> moments = new ArrayList<>();
    private BudgetPilotController.KillResult kill;
    private BudgetPilotController controller;

    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, Map<String, Supplier<Object>> answers) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) -> {
            if (answers.containsKey(method.getName())) return answers.get(method.getName()).get();
            if (method.getName().equals("equals")) return self == args[0];
            if (method.getName().equals("hashCode")) return System.identityHashCode(self);
            Class<?> result = method.getReturnType();
            return result == boolean.class ? (Object) false : result == int.class ? (Object) 0 : null;
        });
    }

    private static NPC cow() { return fake(NPC.class, Map.of("getId", () -> BOSS)); }

    /** The website: one event with a cow, and the attempts it is sent. */
    private String answer(JsonObject sent) {
        switch (sent.get("action").getAsString()) {
            case "discover": return "{\"ranking_enabled\":false,\"pilots\":[{\"pilot_id\":5,\"name\":\"Test\",\"boss\":\"Cow\",\"character\":\"zezima jr\","
                + "\"boss_adapter\":{\"npc_ids\":[" + BOSS + "],\"kill_count_label\":\"\"}}]}";
            case "preview": return "{\"ranking_enabled\":false,\"allowlist\":false,\"prices\":{\"385\":800,\"4151\":2000000},\"equipment_split\":true" + best + "}";
            case "begin": number++; next = 0; return attempt(number, number, 0, "capturing");
            case "append": var frames = sent.getAsJsonArray("frames"); next += frames.size(); return attempt(number, number, next, "capturing");
            case "kill": cheapest = Math.min(cheapest, cost); best = ",\"best_gp\":" + cheapest; return attempt(number, number, next, "sealed").replace("}", ",\"verification\":\"pending\",\"scored_gp\":" + cost + "}");
            case "abort": return "409:{\"error\":\"client_" + sent.get("reason").getAsString() + "\"}";
            default: return "{\"ranking_enabled\":false}";
        }
    }
    private int number, next, cost = 800, cheapest = Integer.MAX_VALUE;
    private String best = ",\"best_gp\":900";

    private void ready() {
        live = true;
        controller = new BudgetPilotController(api, Runnable::run, () -> recording, () -> false);
        controller.listen(new BudgetPilotController.Listener() {
            @Override public void started() { moments.add("started"); }
            @Override public void stopped() { moments.add("stopped"); }
            @Override public void counted(BudgetPilotController.KillResult result) { moments.add("counted"); kill = result; }
        });
        wait(8);
        actions.clear();
    }

    private void wait(int ticks) {
        for (int i = 0; i < ticks; i++) {
            controller.tick(client);
            tick++;
        }
    }

    private void hit(NPC npc) { controller.hitsplat(client, npc, MINE); }

    @Test
    public void theFirstHitStartsAnAttemptAndTheKillEndsIt() {
        ready();
        NPC cow = cow(), neighbour = cow();
        npcs.addAll(List.of(cow, neighbour));
        wait(1);
        actions.clear();
        assertEquals("Cow", controller.waitingFor());
        assertEquals("Your setup", controller.overlay().gpLabel);
        assertEquals(800, controller.setupGp());
        controller.hitsplat(client, cow, THEIRS);
        assertFalse("only the player's own hit", controller.active());
        hit(cow);
        assertTrue(controller.active());
        assertEquals("begin", actions.get(1));
        wait(3);
        controller.npcDied(neighbour, tick, 0); // Someone else's cow, right next to it.
        wait(1);
        assertTrue(controller.active());
        controller.npcDied(cow, tick, 0);
        wait(3);
        assertFalse(controller.active());
        assertEquals("New best, waiting for a staff check", controller.status());
        assertEquals(List.of("started", "counted"), moments);
        assertEquals(800, kill.gp);
        assertEquals(900, kill.best);
        assertFalse(kill.verified);
        assertEquals("Shark", kill.charges.get(0).name);
        assertEquals(800, kill.charges.get(0).gp);
        hit(cow()); // The next one needs no button either.
        assertTrue(controller.active());
    }

    @Test
    public void aKillIsComparedWithTheOnesJustBeforeIt() {
        best = "";
        ready();
        int[][] kills = {{423, -1}, {377, 423}, {377, 377}, {500, 377}};
        for (int[] expected : kills) {
            cost = expected[0];
            NPC cow = cow();
            hit(cow);
            controller.npcDied(cow, tick, 0);
            wait(3);
            assertEquals(expected[0], kill.gp);
            assertEquals(expected[1], kill.best);
            assertEquals(expected[1] == -1 || expected[0] < expected[1], kill.improves());
        }
    }

    @Test
    public void loggingOutPausesThePlayersTimeAndLoggingInLooksAgain() {
        ready();
        assertTrue(controller.inGame());
        controller.loggedOut();
        assertFalse(controller.inGame());
        assertFalse("nothing runs before the first hit", actions.contains("pause"));
        wait(4);
        hit(cow());
        assertTrue(controller.active());
        actions.clear();
        controller.loggedOut();
        assertEquals(List.of("abort logout", "pause"), actions);
        controller.loggedOut();
        assertEquals("only once", 2, actions.size());
        wait(1);
        assertTrue(actions.contains("discover"));
        assertTrue(controller.inGame());
    }

    @Test
    public void aKillInOneHitCountsWhicheverTheGameTellsFirst() {
        ready();
        NPC cow = cow();
        controller.npcDied(cow, tick, 0);
        hit(cow);
        wait(3);
        assertEquals(List.of("started", "counted"), moments);
    }

    @Test
    public void everyEndSaysWhyAndTheRestOfTheFightIsNotANewAttempt() {
        ready();
        Map<Runnable, String> ends = new LinkedHashMap<>();
        ends.put(() -> controller.died(), "death");
        ends.put(() -> controller.bankOpened(), "bank");
        ends.put(() -> wait(101), "left");
        ends.put(() -> recording = false, "switched_off");
        ends.forEach((end, reason) -> {
            NPC cow = cow();
            hit(cow);
            assertTrue(reason, controller.active());
            wait(2);
            actions.clear();
            end.run();
            wait(1);
            assertFalse(reason, controller.active());
            assertTrue(reason + actions, actions.contains("abort " + reason));
            assertFalse(controller.status().isEmpty());
            wait(3);
            hit(cow);
            assertFalse(reason, controller.active());
            wait(6);
        });
        assertFalse(controller.on());
        actions.clear();
        wait(300);
        assertTrue("switched off sends nothing", actions.isEmpty());
    }

    @Test
    public void hoppingAndLoggingOutEndIt() {
        ready();
        hit(cow());
        controller.hopped();
        assertTrue(actions.contains("abort hop"));
        hit(cow());
        assertFalse("not before the items of the new world are there", controller.active());
        wait(8);
        hit(cow());
        assertTrue(controller.active());
        controller.loggedOut();
        assertTrue(actions.contains("abort logout"));
    }

    @Test
    public void aFightThatBeganBeforeRecordingWasReadyIsLeftAlone() {
        recording = false;
        ready();
        NPC cow = cow();
        hit(cow);
        wait(2);
        recording = true;
        wait(20);
        hit(cow);
        assertFalse(controller.active());
        assertTrue(controller.status().contains("The next one is recorded"));
        hit(cow());
        assertTrue(controller.active());
    }

    @Test
    public void emptyHandsAreFineButGearThatIsNotLoadedYetIsNot() {
        bag = null;
        ready();
        assertEquals(0, controller.setupGp());
        hit(cow());
        assertTrue(controller.active());
        wait(2);
        geared = true;
        wait(1);
        assertFalse(controller.active());
        assertTrue(actions.contains("abort recording"));
        wait(3);
        hit(cow());
        assertFalse("nothing starts while the gear can't be read", controller.active());
    }

    @Test
    public void membersItemsAreFreeOnAFreeWorld() {
        freeWorld = true;
        ready();
        assertEquals(0, controller.setupGp());
        hit(cow());
        assertTrue(actions.contains("begin free"));
    }

    @Test
    public void aShortHiccupDoesNotEndTheAttempt() {
        ready();
        hit(cow());
        wait(2);
        website = false;
        wait(20);
        assertTrue(controller.active());
        website = true;
        wait(20);
        assertTrue(controller.active());
        website = false;
        wait(80);
        assertFalse(controller.active());
        assertEquals("The connection was lost, so this attempt couldn't be finished.", controller.status());
    }

    @Test
    public void anAttemptLeftOpenByACrashIsClosedAndANewOneStarted() {
        ready();
        replies.add("{\"ranking_enabled\":false}");
        replies.add(attempt(7, 1, 12, "capturing"));
        replies.add("409:{\"error\":\"client_connection\",\"attempt_id\":7,\"ranking_enabled\":false}");
        replies.add(attempt(2, 2, 0, "capturing"));
        number = 2;
        hit(cow());
        assertEquals(List.of("activate", "begin", "abort connection", "begin"), actions.subList(0, 4));
        assertTrue(controller.active());
    }

    @Test
    public void anAttemptTheWebsiteExpiredIsFollowedByANewStart() {
        ready();
        replies.add("{\"ranking_enabled\":false}");
        replies.add("409:{\"error\":\"capture_expired\",\"attempt_id\":7,\"ranking_enabled\":false}");
        replies.add(attempt(2, 2, 0, "capturing"));
        number = 2;
        hit(cow());
        assertTrue(controller.active());
    }

    @Test
    public void aRefusalIsToldInPlainWords() {
        ready();
        replies.add("{\"ranking_enabled\":false}");
        replies.add("409:{\"error\":\"challenge_expired\"}");
        hit(cow());
        assertFalse(controller.active());
        assertEquals("Your time for this event is up.", controller.status());
        assertTrue("no attempt was opened, so none ended", moments.isEmpty());
    }

    @Test
    public void aKillPlaysOnlyItsBestNews() {
        long[][] kills = {{800, 900, -1}, {800, -1, 700}, {800, 900, 850}};
        var sounds = List.of(BannerSoundService.BingoCue.PERSONAL_BEST, BannerSoundService.BingoCue.PERSONAL_BEST,
            BannerSoundService.BingoCue.EVENT_RECORD);
        for (int i = 0; i < kills.length; i++)
            assertEquals(sounds.get(i), SoulrendPlugin.killSound(new BudgetPilotController.KillResult(
                "Test", "Cow", kills[i][0], kills[i][1], kills[i][2], false, List.of())));
    }
}
