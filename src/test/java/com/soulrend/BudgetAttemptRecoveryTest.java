package com.soulrend;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.EnumComposition;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Deque;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.function.Supplier;
import net.runelite.api.Client;
import net.runelite.api.Hitsplat;
import net.runelite.api.HitsplatID;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.MenuAction;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.PlayerComposition;
import net.runelite.api.Skill;
import net.runelite.api.WorldType;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.widgets.Widget;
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
    private int x = 3000, cannon;
    private int amount = 1, hitpoints = 99, strength = 99;
    private String itemName = "Shark";
    private JsonObject begun, killed;
    private final List<JsonObject> frames = new ArrayList<>();
    private boolean geared, freeWorld, recording = true, website = true;
    private final PlayerComposition outfit = fake(PlayerComposition.class, Map.of("getEquipmentId", () -> geared ? 4151 : -1));
    private final Player me = fake(Player.class, Map.of("getPlayerComposition", () -> outfit, "getWorldLocation", () -> new WorldPoint(x, 3200, 0),
        "getLocalLocation", () -> new LocalPoint(0, 0, -1)));
    private final ItemContainer inventory = fake(ItemContainer.class, Map.of("getItems", () -> new Item[]{new Item(bag, amount)}));
    private int stamina, immune, energy = 5000;
    private int evidence = 2, runes, ammo;
    private boolean storage;
    private final Set<Integer> varbits = new HashSet<>();
    private final WorldView view = fake(WorldView.class, Map.of("npcs", () -> fake(IndexedObjectSet.class, Map.of("iterator", npcs::iterator)),
        "getBaseX", () -> x, "getBaseY", () -> 3200));
    private final Client client = fake(Client.class, more(Map.of(
        "getLocalPlayer", () -> me, "getTickCount", () -> tick, "getVarpValue", (Answer) args -> (int) args[0] == VarPlayerID.POISON ? immune : (int) args[0] == VarPlayerID.DROPCANNON ? cannon
            : (int) args[0] == VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO ? 11212 : (int) args[0] == VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO_AMOUNT ? ammo : 0,
        // The worn container is null, as it is for someone who has worn nothing since logging in.
        "getItemContainer", (Answer) args -> (int) args[0] == InventoryID.INV && bag != null ? inventory : null,
        "getBoostedSkillLevel", (Answer) args -> args[0] == Skill.HITPOINTS ? hitpoints : args[0] == Skill.STRENGTH ? strength : 99,
        "getRealSkillLevel", () -> 99,
        "getWorldType", () -> freeWorld ? EnumSet.noneOf(WorldType.class) : EnumSet.of(WorldType.MEMBERS),
        "getItemDefinition", () -> fake(ItemComposition.class, Map.of("getName", () -> itemName, "getNote", () -> -1, "isMembers", () -> true)),
        "getTopLevelWorldView", () -> view,
        "getWorldView", () -> view), Map.of("getWidget", () -> storage ? fake(Widget.class, Map.of()) : null,
        "getEnum", () -> fake(EnumComposition.class, Map.of("getIntValue", (Answer) args -> (int) args[0] == 9 ? 560 : -1)),
        "getVarbitValue", (Answer) args -> (int) args[0] == VarbitID.RUNE_POUCH_TYPE_2 ? 9 : (int) args[0] == VarbitID.RUNE_POUCH_QUANTITY_2 ? runes
            : (int) args[0] == VarbitID.STAMINA_DURATION ? stamina : varbits.contains(args[0]) ? 1 : 0, "getEnergy", () -> energy)));
    private final List<String> moments = new ArrayList<>();
    private BudgetPilotController.KillResult kill;
    private String told;
    private BudgetPilotController controller;

    /** An answer that depends on what is asked. */
    private interface Answer extends Supplier<Object> {
        Object to(Object[] args);
        @Override default Object get() { return to(new Object[0]); }
    }

    private static Map<String, Supplier<Object>> more(Map<String, Supplier<Object>> answers, Map<String, Supplier<Object>> others) {
        Map<String, Supplier<Object>> all = new HashMap<>(answers);
        all.putAll(others);
        return all;
    }

    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, Map<String, Supplier<Object>> answers) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) -> {
            if (answers.get(method.getName()) instanceof Answer) return ((Answer) answers.get(method.getName())).to(args);
            if (answers.containsKey(method.getName())) return answers.get(method.getName()).get();
            if (method.getName().equals("equals")) return self == args[0];
            if (method.getName().equals("hashCode")) return System.identityHashCode(self);
            Class<?> result = method.getReturnType();
            return result == boolean.class ? (Object) false : result == int.class ? (Object) 0 : null;
        });
    }

    private static NPC cow() { return npc(BOSS); }
    private static NPC npc(int id) { return fake(NPC.class, Map.of("getId", () -> id)); }

    /** The website: one event with a cow, and the attempts it is sent. */
    private String answer(JsonObject sent) {
        switch (sent.get("action").getAsString()) {
            case "discover": return "{\"ranking_enabled\":false,\"pilots\":[{\"pilot_id\":5,\"name\":\"Test\",\"boss\":\"Cow\",\"character\":\"zezima jr\","
                + "\"boss_adapter\":{\"npc_ids\":[" + BOSS + "],\"kill_count_label\":\"\"}" + bossFight + "}]}";
            case "preview": return "{\"ranking_enabled\":false,\"evidence\":" + evidence + ",\"allowlist\":false,\"prices\":{\"560\":100,\"11212\":1000,\"385\":800,\"4151\":2000000},\"equipment_split\":true" + best + "}";
            case "begin": begun = sent; number++; next = 0; return attempt(number, number, 0, "capturing");
            case "append": for (var frame : sent.getAsJsonArray("frames")) { frames.add(frame.getAsJsonObject()); next++; } return attempt(number, number, next, "capturing");
            case "kill": killed = sent; cheapest = Math.min(cheapest, cost); best = ",\"best_gp\":" + cheapest; return attempt(number, number, next, "sealed").replace("}", ",\"verification\":\"pending\",\"scored_gp\":" + cost + "}");
            case "abort": refusedItem = sent.has("item") ? sent.get("item").getAsInt() : null; return "409:{\"error\":\"client_" + sent.get("reason").getAsString() + "\"}";
            default: return "{\"ranking_enabled\":false}";
        }
    }
    private int number, next, cost = 800, cheapest = Integer.MAX_VALUE;
    private String best = ",\"best_gp\":900";
    private Integer refusedItem;
    private String bossFight = "";

    private void ready() {
        live = true;
        controller = new BudgetPilotController(api, Runnable::run, () -> recording, () -> false);
        controller.listen(new BudgetPilotController.Listener() {
            @Override public void started() { moments.add("started"); }
            @Override public void stopped(String why) { moments.add("stopped"); told = why; }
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
        assertEquals("This setup", controller.overlay().label);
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

    private static Hitsplat splat(int type, int amount) {
        return fake(Hitsplat.class, Map.of("getHitsplatType", () -> type, "getAmount", () -> amount,
            "isMine", () -> type == HitsplatID.DAMAGE_ME, "isOthers", () -> type == HitsplatID.DAMAGE_OTHER));
    }

    @Test
    public void aBossThatWasHurtByOthersOrBeforeTheAttemptIsReported() {
        ready();
        controller.healthFrom(id -> 8);
        // The hits, and {what others did, what was off before the attempt}.
        Map<List<Hitsplat>, int[]> kills = new LinkedHashMap<>();
        kills.put(List.of(splat(HitsplatID.DAMAGE_ME, 8)), new int[]{0, 0});
        kills.put(List.of(splat(HitsplatID.DAMAGE_ME, 3), splat(HitsplatID.VENOM, 2), splat(HitsplatID.POISON, 3)), new int[]{0, 0});
        kills.put(List.of(splat(HitsplatID.DAMAGE_ME, 6), splat(HitsplatID.HEAL, 4), splat(HitsplatID.DAMAGE_ME, 6)), new int[]{0, 0});
        kills.put(List.of(splat(HitsplatID.DAMAGE_OTHER, 0), splat(HitsplatID.DAMAGE_ME, 8)), new int[]{0, 0});
        kills.put(List.of(splat(HitsplatID.DAMAGE_ME, 5)), new int[]{0, 3}); // It had 5 left when the player came back.
        kills.put(List.of(splat(HitsplatID.DAMAGE_OTHER, 6), splat(HitsplatID.DAMAGE_ME, 2)), new int[]{6, 0});
        kills.put(List.of(splat(HitsplatID.DAMAGE_ME, 7), splat(HitsplatID.HEAL, 5), splat(HitsplatID.DAMAGE_ME, 3), splat(HitsplatID.DAMAGE_OTHER, 3)), new int[]{3, 0});
        kills.forEach((hits, expected) -> {
            killed = null;
            NPC cow = cow();
            for (Hitsplat hit : hits) {
                controller.hitsplat(client, cow, hit);
                wait(1);
            }
            controller.npcDied(cow, tick, 0);
            wait(3);
            assertEquals(expected[0], killed.has("others_damage") ? killed.get("others_damage").getAsInt() : 0);
            assertEquals(expected[1], killed.has("earlier_damage") ? killed.get("earlier_damage").getAsInt() : 0);
        });
        controller.healthFrom(id -> null); // Nothing known about this monster: only other players' hits tell.
        killed = null;
        NPC cow = cow();
        controller.hitsplat(client, cow, splat(HitsplatID.DAMAGE_ME, 1));
        controller.npcDied(cow, tick, 0);
        wait(3);
        assertFalse(killed.has("earlier_damage"));
    }

    private void use(String option) {
        controller.itemClicked(option, bag);
        amount--;
        wait(1);
    }

    private void fight() {
        begun = killed = null;
        NPC cow = cow();
        hit(cow);
        wait(2);
        controller.npcDied(cow, tick, 0);
        wait(3);
        assertNotNull(killed);
    }

    @Test
    public void whatWasEatenOrDrunkBeforeTheFightIsSentOnce() {
        amount = 28;
        ready();
        use("Drop");
        use("Eat"); // Only healed.
        hitpoints = 110;
        use("Eat");
        wait(20);
        assertEquals("26 fish, and the one that went above full health", 25 * 800 + 800, controller.setupGp());
        fight();
        assertEquals("[[385,12,false],[385,12,true]]", begun.get("prepot").toString());
        assertFalse(begun.has("unseen_boost"));
        fight(); // Still above full health: that one counts again, the other was part of the kill before.
        assertEquals(1, begun.getAsJsonArray("prepot").size());
        hitpoints = 99;
        wait(1);
        fight();
        assertFalse(begun.has("prepot"));
        use("Eat"); // More than five minutes before the next fight, and nothing left of it.
        wait(510);
        fight();
        assertFalse(begun.has("prepot"));
        strength = 118; // Drunk without the plugin.
        wait(1);
        fight();
        assertTrue(begun.get("unseen_boost").getAsBoolean());
    }

    @Test
    public void somethingEatenJustBeforeTheFirstHitIsPaidOnce() {
        amount = 5;
        ready();
        wait(20);
        hitpoints = 120;
        use("Eat"); // The recording starts before this, with all five.
        fight();
        assertFalse(begun.has("prepot"));
        assertFalse(begun.has("unseen_boost"));
        assertEquals(5, frames.get(0).getAsJsonObject("holdings").get("385").getAsInt());
    }

    @Test
    public void ownThingsPickedUpAgainAreReported() {
        amount = 5;
        ready();
        hit(cow());
        wait(2);
        amount = 2;
        wait(2);
        amount = 5;
        controller.ownItemLeftGround(385, 3);
        wait(1);
        assertTrue(controller.overlay().gp == 4000);
        amount = 8; // Someone else's.
        wait(12);
        assertEquals(6400, controller.overlay().gp);
        var own = new ArrayList<String>();
        for (var frame : frames) if (frame.has("own")) own.add(frame.get("own").toString());
        assertEquals(List.of("{\"385\":3}"), own);
    }

    @Test
    public void aCannonThatIsPickedUpAgainIsReportedAsTheirOwn() {
        bag = 6;
        ready();
        hit(cow());
        wait(2);
        bag = 385;
        cannon = 4;
        wait(5);
        cannon = 0;
        bag = 6;
        wait(12);
        var own = new ArrayList<String>();
        for (var frame : frames) if (frame.has("own")) own.add(frame.get("own").toString());
        assertEquals(List.of("{\"6\":1}"), own);
    }

    @Test
    public void aDrinkThatRaisesNothingCountsWhileItWorks() {
        itemName = "Stamina potion(4)";
        amount = 20;
        ready();
        controller.itemClicked("Drink", bag);
        amount--;
        stamina = 200;
        wait(1);
        assertEquals("19 potions and a dose", 19 * 800 + 200, controller.setupGp());
        wait(10);
        fight();
        assertEquals("[[385,1,false]]", begun.get("prepot").toString().replaceAll(",[0-9]+,", ",1,"));
        fight(); // It still works: the next kill has it too.
        assertEquals(1, begun.getAsJsonArray("prepot").size());
        stamina = 0;
        wait(1);
        fight();
        assertFalse(begun.has("prepot"));
        controller.itemClicked("Drink", bag); // Immune to venom for longer than five minutes.
        amount--;
        immune = -40;
        wait(1);
        wait(700);
        fight();
        assertEquals(1, begun.getAsJsonArray("prepot").size());
        controller.itemClicked("Drink", bag); // A new dose takes over from the old one.
        amount--;
        immune = -50;
        wait(10);
        fight();
        assertEquals(1, begun.getAsJsonArray("prepot").size());
        immune = 0;
        itemName = "Purple sweets"; // Food, but not only for healing.
        wait(510);
        controller.itemClicked("Eat", bag);
        amount--;
        energy += 1000;
        wait(10);
        fight();
        assertTrue(begun.getAsJsonArray("prepot").get(0).getAsJsonArray().get(2).getAsBoolean());
    }

    @Test
    public void runesInAPouchAndAmmoInAQuiverCountLikeTheBag() {
        int[][] cases = {{2, 12791, 0}, {3, 12791, 5000}, {3, 28951, 20000}, {3, 385, 800}}; // An older website; no pouch or quiver with them.
        runes = 50;
        ammo = 20;
        for (int[] row : cases) {
            evidence = row[0];
            bag = row[1];
            ready();
            assertEquals(row[1] + " with evidence " + row[0], row[2], controller.setupGp());
        }
        evidence = 3;
        bag = 27281;
        ready();
        frames.clear();
        NPC cow = cow();
        hit(cow);
        wait(2);
        runes = 40; // Cast.
        wait(1);
        bag = 385; // Dropped, and picked up again.
        wait(2);
        bag = 27281;
        wait(2);
        runes = 45; // Looted into it: not theirs before.
        wait(2);
        controller.npcDied(cow, tick, 0);
        wait(12);
        assertEquals("{\"27281\":1,\"560\":50}", frames.get(0).get("holdings").toString().replace("{\"560\":50,\"27281\":1}", "{\"27281\":1,\"560\":50}"));
        var own = new ArrayList<String>();
        for (var frame : frames) if (frame.has("own")) own.add(frame.get("own").toString());
        assertEquals(List.of("{\"560\":40}"), own);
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
    public void anUntradeableEndsItAtOnceAndSaysWhich() {
        best = ",\"untradeables\":[6570]";
        itemName = "Fire cape";
        ready();
        String why = "Fire cape is untradeable, and this event doesn't allow that. This attempt is over.";
        // In the bag from the start: the website hears of the attempt too.
        bag = 6570;
        wait(1);
        assertEquals("no price to show for it", -1, controller.setupGp());
        NPC cow = cow();
        hit(cow);
        assertFalse(controller.active());
        assertEquals(why, controller.status());
        assertEquals(why, told);
        assertTrue("" + actions, actions.contains("begin") && actions.contains("abort untradeable"));
        assertEquals((Integer) 6570, refusedItem);
        bag = 385;
        wait(3);
        actions.clear();
        hit(cow);
        assertFalse("the rest of this fight is not a new attempt", controller.active());
        assertEquals(why, controller.status());
        // Picked up or put on halfway.
        hit(cow());
        assertTrue(controller.active());
        wait(2);
        bag = 6570;
        wait(1);
        assertFalse(controller.active());
        assertEquals(why, controller.status());
        assertTrue("" + actions, actions.contains("abort untradeable"));
        assertEquals(List.of("stopped", "started", "stopped"), moments.subList(moments.size() - 3, moments.size()));
    }

    @Test
    public void teleportingEndsItAtOnceAndNothingElseThatMovesThePlayerDoes() {
        ready();
        NPC cow = cow();
        npcs.add(cow);
        hit(cow);
        wait(2);
        x += 12; // A push or a shortcut.
        wait(4);
        for (int i = 0; i < 40; i++) { // Running into a new area.
            x += 2;
            wait(1);
        }
        assertTrue(controller.active());
        x += 6400; // The boss takes the player along.
        wait(4);
        assertTrue(controller.active());
        npcs.clear();
        x += 500; // Not there for longer than a moment.
        wait(1);
        x -= 500;
        wait(4);
        assertTrue(controller.active());
        controller.clicked(MenuAction.GAME_OBJECT_FIRST_OPTION, "Climb-down", new WorldPoint(x + 1, 3200, 0));
        controller.clicked(MenuAction.CC_OP, "Eat", new WorldPoint(0, 0, 0)); // On the way to the ladder.
        x += 6400;
        wait(4);
        assertTrue(controller.active());
        actions.clear();
        npcs.add(cow); // Still in view at the moment itself.
        x += 300;
        wait(1);
        npcs.clear();
        wait(2);
        assertFalse(controller.active());
        assertTrue("" + actions, actions.contains("abort teleport"));
        assertEquals("You teleported away, so this attempt is over.", controller.status());
        // A portal, and a ladder the player walked away from again.
        for (var click : List.of(MenuAction.GAME_OBJECT_FIRST_OPTION, MenuAction.WALK)) {
            wait(8);
            hit(cow());
            wait(2);
            controller.clicked(MenuAction.GAME_OBJECT_SECOND_OPTION, "Climb-up", new WorldPoint(x, 3200, 0));
            controller.clicked(click, "Teleport", new WorldPoint(x, 3200, 0));
            x += 300;
            wait(3);
            assertFalse(controller.active());
        }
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
                "Test", "Cow", kills[i][0], kills[i][1], kills[i][2], false)));
    }

    // Bosses that no single death ends -------------------------------------------------------------------
    private static final int INSIDE = 6400, REGION = 25650;

    private void boss(String fight) {
        bossFight = ",\"boss_fight\":{" + fight.replace('\'', '"') + "}";
        ready();
    }

    private void damage(NPC npc, int type, int amount) {
        controller.hitsplat(client, npc, splat(type, amount));
        wait(1);
    }

    private void says(String message) { controller.gameMessage(message, tick, 0); }

    private void enter() {
        x = INSIDE;
        wait(1);
    }

    @Test
    public void aBossWithPhasesEndsWithTheCountNotWithADeath() {
        boss("'npc_ids':[10,11],'part_ids':[12],'kill_count_label':'Alchemical Hydra','by_count':true,'health':100");
        NPC first = npc(10), second = npc(11), tail = npc(12);
        damage(first, HitsplatID.DAMAGE_ME, 50);
        assertTrue(controller.active());
        controller.npcDied(first, tick, 0);
        wait(3);
        assertTrue("the next phase", controller.active());
        damage(tail, HitsplatID.DAMAGE_OTHER, 7);
        damage(second, HitsplatID.DAMAGE_ME, 48);
        controller.npcDied(second, tick, 0);
        wait(2);
        says("Your Vorkath kill count is: 3.");
        assertTrue(controller.active());
        int last = tick - 1;
        says("Your Alchemical Hydra kill count is: 1,204.");
        bag = 4151; // The loot is not part of it.
        wait(3);
        assertFalse(controller.active());
        assertEquals(11, killed.get("npc_id").getAsInt());
        assertEquals(1204, killed.get("kill_count").getAsInt());
        assertEquals(last, killed.get("kill_tick").getAsInt());
        assertEquals(7, killed.get("others_damage").getAsInt());
        assertFalse("a few points can go unseen", killed.has("earlier_damage"));
        assertFalse(frames.get(frames.size() - 1).get("holdings").toString().contains("4151"));
        bag = 385;
        killed = null;
        damage(npc(10), HitsplatID.DAMAGE_ME, 60); // It had 60 left.
        says("Your Alchemical Hydra kill count is: 1,205.");
        wait(3);
        assertEquals(40, killed.get("earlier_damage").getAsInt());
    }

    @Test
    public void anUnrecordedKillIsOverOnceItIsCounted() {
        boss("'npc_ids':[10,11],'kill_count_label':'Zulrah','by_count':true,'health':0");
        NPC first = npc(10);
        damage(first, HitsplatID.DAMAGE_ME, 5);
        controller.bankOpened();
        wait(3);
        damage(first, HitsplatID.DAMAGE_ME, 5);
        assertFalse(controller.active());
        says("Your Zulrah kill count is: 8.");
        damage(first, HitsplatID.DAMAGE_ME, 5);
        assertTrue(controller.active());
    }

    @Test
    public void aCaveOrRaidIsOneAttemptFromTheFirstMonsterToTheEnd() {
        boss("'npc_ids':[10],'kill_count_label':'Chambers of Xeric','by_count':true,'health':50,'regions':[" + REGION + "],'visit':true,'supplies':true");
        damage(npc(77), HitsplatID.DAMAGE_ME, 5);
        assertFalse("outside", controller.active());
        enter();
        NPC guard = npc(77);
        damage(guard, HitsplatID.DAMAGE_ME, 5);
        assertTrue(controller.active());
        controller.npcDied(guard, tick, 0);
        wait(150);
        assertTrue("walking to the next room", controller.active());
        NPC olm = npc(10);
        damage(olm, HitsplatID.DAMAGE_ME, 50);
        x = 3000; // Put outside with the reward, just before the message.
        bag = 4151;
        wait(2);
        says("Your completed Chambers of Xeric count is: 12.");
        wait(3);
        assertEquals(12, killed.get("kill_count").getAsInt());
        assertFalse(frames.get(frames.size() - 1).get("holdings").toString().contains("4151"));
        assertFalse(killed.has("others_damage") || killed.has("earlier_damage"));
        bag = 385;
        wait(5);
        enter();
        damage(npc(77), HitsplatID.DAMAGE_ME, 5);
        assertTrue("a new visit", controller.active());
        x = 3000;
        wait(5);
        assertTrue(controller.active());
        x = INSIDE; // Back in time: nothing was lost.
        wait(1);
        assertTrue(controller.active());
        actions.clear();
        x = 3000;
        wait(10);
        assertFalse(controller.active());
        assertTrue("" + actions, actions.contains("abort left"));
    }

    @Test
    public void onlyAWholeVisitCountsAndOnlyInTheRightMode() {
        boss("'npc_ids':[10],'kill_count_label':'Theatre of Blood: Hard Mode','by_count':true,'health':0,'regions':[" + REGION + "],'visit':true");
        enter();
        damage(npc(5), HitsplatID.DAMAGE_ME, 5);
        actions.clear();
        says("Your completed Theatre of Blood count is: 4.");
        assertFalse(controller.active());
        assertTrue("" + actions, actions.contains("abort incomplete"));
        damage(npc(5), HitsplatID.DAMAGE_ME, 5);
        assertFalse("still the same visit", controller.active());
        x = 3000;
        wait(2);
        enter();
        damage(npc(5), HitsplatID.DAMAGE_ME, 5);
        assertTrue(controller.active());
        controller.loggedOut();
        wait(6);
        damage(npc(5), HitsplatID.DAMAGE_ME, 5);
        assertFalse("logged in halfway", controller.active());
    }

    @Test
    public void everyBrotherHasToBeBeatenBeforeTheChest() {
        boss("'npc_ids':[10,11],'kill_count_label':'Barrows','by_count':true,'health':0,'regions':[" + REGION + "],'untouched_varbits':[1,2],'finished_varbits':[1,2]");
        for (boolean both : new boolean[]{false, true}) {
            x = 3000;
            varbits.clear();
            wait(1);
            enter();
            killed = null;
            damage(npc(10), HitsplatID.DAMAGE_ME, 5);
            assertTrue(controller.active());
            varbits.add(1);
            wait(2);
            damage(npc(11), HitsplatID.DAMAGE_ME, 5);
            if (both) varbits.add(2);
            wait(2);
            says("Your Barrows chest count is: 30.");
            wait(3);
            assertFalse(controller.active());
            assertEquals(both, killed != null);
        }
        wait(5);
        damage(npc(10), HitsplatID.DAMAGE_ME, 5);
        assertFalse("some are dead already", controller.active());
        varbits.clear();
        wait(5);
        damage(npc(10), HitsplatID.DAMAGE_ME, 5);
        assertTrue("the next run can follow without leaving", controller.active());
    }

    @Test
    public void whatAPlaceHandsOutIsNeverRefusedButTheStartingGearIs() {
        best = ",\"untradeables\":[6570]";
        boss("'npc_ids':[10],'kill_count_label':'Tombs of Amascut','by_count':true,'health':0,'regions':[" + REGION + "],'visit':true,'supplies':true");
        enter();
        damage(npc(5), HitsplatID.DAMAGE_ME, 5);
        bag = 6570;
        wait(2);
        assertTrue(controller.active());
        x = 3000;
        wait(12);
        enter();
        damage(npc(5), HitsplatID.DAMAGE_ME, 5);
        assertFalse(controller.active());
        assertTrue(controller.status(), controller.status().contains("untradeable"));
    }

    @Test
    public void whatComesBackFromARaidsStorageIsReportedAsTheirOwn() {
        amount = 5;
        boss("'npc_ids':[10],'kill_count_label':'Chambers of Xeric','by_count':true,'health':0,'regions':[" + REGION + "],'visit':true,'supplies':true");
        enter();
        damage(npc(5), HitsplatID.DAMAGE_ME, 5);
        storage = true;
        amount = 2;
        wait(2);
        amount = 5;
        wait(1);
        storage = false;
        assertEquals(4000, controller.overlay().gp);
        wait(12);
        var own = new ArrayList<String>();
        for (var frame : frames) if (frame.has("own")) own.add(frame.get("own").toString());
        assertEquals(List.of("{\"385\":3}"), own);
    }
}
