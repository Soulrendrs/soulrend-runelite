package com.soulrend;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.GraphicsObject;
import net.runelite.api.Hitsplat;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.Model;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.Projectile;
import net.runelite.api.Scene;
import net.runelite.api.Texture;
import net.runelite.api.TextureProvider;
import net.runelite.api.Tile;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.junit.Test;

import static org.junit.Assert.*;

/** What the killcam films and sends, with a made-up fight. */
public class KillcamTest {
    private static final int BOSS = 2790, OTHER_NPC = 50;

    // A small game --------------------------------------------------------------------------------------
    private int cycle = 5000, tick = 10;
    private Actor myTarget, bossTarget;
    private int myAnimation = -1;
    private boolean modelsBroken, screenBroken;
    private boolean textured, everyPoseNew, thralls;
    private short prayer = -1;
    private final List<GraphicsObject> effects = new ArrayList<>();
    private final List<NPC> npcs = new ArrayList<>();
    private final List<Projectile> shots = new ArrayList<>();
    private WorldView view;
    private final Player me = person(Player.class, "Me", 0, 6400, () -> myTarget);
    private final Player stranger = person(Player.class, "Stranger", 0, 6500, () -> null);
    private final NPC boss = person(NPC.class, "Boss", BOSS, 6656, () -> bossTarget);
    private final Client client = client();

    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, Map<String, Supplier<Object>> answers) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) -> {
            if (answers.containsKey(method.getName())) return answers.get(method.getName()).get();
            switch (method.getName()) {
                case "equals": return self == args[0];
                case "hashCode": return System.identityHashCode(self);
                case "toString": return type.getSimpleName();
                default:
            }
            Class<?> result = method.getReturnType();
            if (result == boolean.class) return false;
            if (result == int.class) return 0;
            if (result == double.class) return 0.0;
            return null;
        });
    }

    private <T extends Actor> T person(Class<T> type, String name, int id, int x, Supplier<Object> target) {
        Map<String, Supplier<Object>> answers = new HashMap<>();
        answers.put("getName", () -> name);
        answers.put("getId", () -> id);
        answers.put("getLocalLocation", () -> new LocalPoint(x, 6400, -1));
        answers.put("getWorldView", () -> view);
        answers.put("getInteracting", target);
        answers.put("getAnimation", () -> type == Player.class ? myAnimation : -1);
        answers.put("getPoseAnimationFrame", () -> everyPoseNew ? cycle : 0);
        answers.put("getCombatLevel", () -> 100);
        answers.put("getGraphic", () -> -1);
        answers.put("getOverheadArchiveIds", () -> new int[]{440});
        answers.put("getOverheadSpriteIds", () -> new short[]{prayer});
        answers.put("getHealthRatio", () -> -1);
        answers.put("getModel", () -> {
            if (modelsBroken) throw new IllegalStateException("No model");
            if (everyPoseNew) return triangle(id + 100, cycle);
            return textured && id == BOSS ? texturedTriangle() : triangle(id + 100);
        });
        return fake(type, answers);
    }

    private static Model texturedTriangle() {
        Model plain = triangle(60);
        return (Model) Proxy.newProxyInstance(Model.class.getClassLoader(), new Class<?>[]{Model.class}, (self, method, args) ->
            method.getName().equals("getFaceTextures") ? new short[]{0} : method.invoke(plain, args));
    }

    private static Model triangle(int color) { return triangle(color, 0); }

    private static Model triangle(int color, int size) {
        Map<String, Supplier<Object>> answers = new HashMap<>();
        answers.put("getVerticesCount", () -> 3);
        answers.put("getVerticesX", () -> new float[]{0, 10 + size, 0});
        answers.put("getVerticesY", () -> new float[]{0, 0, -10});
        answers.put("getVerticesZ", () -> new float[3]);
        answers.put("getFaceCount", () -> 1);
        for (int i = 1; i <= 3; i++) {
            int corner = i - 1;
            answers.put("getFaceIndices" + i, () -> new int[]{corner});
            answers.put("getFaceColors" + i, () -> new int[]{color});
        }
        return fake(Model.class, answers);
    }

    /** The boss of this test wears the game's texture 0, a red one that flows upwards. */
    private final TextureProvider textures = fake(TextureProvider.class, Map.of(
        "load", () -> { int[] red = new int[128 * 128]; Arrays.fill(red, 0xFF0000); red[0] = 0; return red; },
        "getTextures", () -> new Texture[]{fake(Texture.class, Map.of("getAnimationDirection", () -> 1, "getAnimationSpeed", () -> 2))}));

    private Client client() {
        view = fake(WorldView.class, Map.of(
            "npcs", () -> fake(IndexedObjectSet.class, Map.of("iterator", npcs::iterator)),
            "getScene", () -> fake(Scene.class, Map.of("getTiles", () -> new Tile[4][104][104])),
            "getTileHeights", () -> new int[4][105][105],
            "getGraphicsObjects", () -> fake(net.runelite.api.Deque.class, Map.of("iterator", effects::iterator))));
        Map<String, Supplier<Object>> answers = new HashMap<>();
        answers.put("getLocalPlayer", () -> me);
        answers.put("getTopLevelWorldView", () -> view);
        answers.put("getGameCycle", () -> cycle);
        answers.put("getTickCount", () -> tick);
        answers.put("getProjectiles", () -> fake(net.runelite.api.Deque.class, Map.of("iterator", shots::iterator)));
        answers.put("getTextureProvider", () -> textures);
        answers.put("getVarbitValue", () -> thralls ? 1 : 0);
        answers.put("getScale", () -> { if (screenBroken) throw new IllegalStateException("No camera"); return 512; });
        answers.put("getItemContainer", () -> fake(ItemContainer.class, Map.of("getItems", () -> new Item[]{new Item(385, 1)})));
        return fake(Client.class, answers);
    }

    private Projectile shot(Actor from, Actor to) {
        return fake(Projectile.class, Map.of("getSourceActor", () -> from, "getTargetActor", () -> to,
            "getRemainingCycles", () -> 50, "getModel", () -> triangle(7), "getX", () -> 6400.0, "getY", () -> 6400.0));
    }

    private void film(KillcamRecorder recorder, int cycles) {
        for (int i = 0; i < cycles; i++) {
            cycle++;
            recorder.clientTick(client);
            if (cycle % 30 == 0) recorder.gameTick(client);
        }
    }

    private static JsonObject header(byte[] film) throws Exception {
        ByteBuffer data = ByteBuffer.wrap(new GZIPInputStream(new ByteArrayInputStream(film)).readAllBytes()).order(ByteOrder.LITTLE_ENDIAN);
        byte[] mark = new byte[4];
        data.get(mark);
        assertEquals("SKC1", new String(mark, StandardCharsets.US_ASCII));
        byte[] json = new byte[data.getInt()];
        data.get(json);
        JsonObject header = new Gson().fromJson(new String(json, StandardCharsets.UTF_8), JsonObject.class);
        int size = 0;
        for (var mesh : header.getAsJsonArray("meshes")) {
            var shape = mesh.getAsJsonArray();
            size += shape.get(1).getAsInt() * (12 + shape.get(2).getAsInt());
        }
        for (var pose : header.getAsJsonArray("poses"))
            size += header.getAsJsonArray("meshes").get(pose.getAsInt()).getAsJsonArray().get(0).getAsInt() * 6;
        if (header.has("pictures")) {
            for (var picture : header.getAsJsonArray("pictures")) {
                int side = picture.getAsJsonArray().get(0).getAsInt();
                size += side * side * 2;
            }
            for (var painted : header.getAsJsonArray("painted")) size += painted.getAsJsonArray().get(1).getAsInt() * 16;
        }
        assertEquals("shapes", size, data.remaining());
        return header;
    }

    // The recorder --------------------------------------------------------------------------------------
    private static Hitsplat hit(int amount, boolean mine) {
        return fake(Hitsplat.class, Map.of("getAmount", () -> amount, "getHitsplatType", () -> 16, "isMine", () -> mine));
    }

    @Test
    public void filmsFromTheFirstAttackUntilTheDeathIsOver() throws Exception {
        var recorder = new KillcamRecorder(new int[]{BOSS});
        npcs.add(boss);
        film(recorder, 500); // Walking around next to it is not a fight.
        assertNull(new KillcamRecorder(new int[]{BOSS}).take());
        myTarget = boss;
        film(recorder, 300); // Neither is running up to it,
        myAnimation = 829;
        film(recorder, 100); // or eating on the way.
        myAnimation = -1;
        film(recorder, 200);
        myAnimation = 426;
        film(recorder, 60); // The arrow is in the air.
        recorder.hit(boss, hit(21, true), cycle);
        myAnimation = -1;
        film(recorder, 40);
        recorder.died(boss, cycle);
        film(recorder, 100);
        assertFalse(recorder.finished(cycle));
        npcs.remove(boss);
        film(recorder, 1);
        assertTrue("the body is gone", recorder.finished(cycle));
        film(recorder, 500);
        JsonObject film = header(recorder.take().encode(new Gson()));
        assertEquals(99, film.get("kill").getAsInt());
        assertEquals(199, film.get("length").getAsInt());
        assertEquals(List.of("player", "boss"), kinds(film));
        assertEquals("[[59,1,21,16]]", film.get("hits").toString());
        // Places count from the boss's spot, so the film does not say where in the world it was.
        assertEquals(-256, film.getAsJsonArray("actors").get(0).getAsJsonObject().getAsJsonArray("move").get(1).getAsInt());
        assertNull("only once", recorder.take());
    }

    @Test
    public void aBossThatHitsFirstStartsTheFightAndABodyThatStaysDoesNotKeepItGoing() throws Exception {
        var recorder = new KillcamRecorder(new int[]{BOSS});
        bossTarget = me;
        npcs.add(boss);
        film(recorder, 200);
        recorder.hit(me, hit(5, false), cycle);
        recorder.hit(boss, hit(9, false), cycle - 100); // Someone else's hit is not our fight.
        film(recorder, 50);
        recorder.died(boss, cycle);
        film(recorder, 299);
        assertFalse(recorder.finished(cycle));
        film(recorder, 5);
        assertTrue(recorder.finished(cycle));
        JsonObject film = header(recorder.take().encode(new Gson()));
        assertEquals(50, film.get("kill").getAsInt());
        assertTrue(film.get("length").getAsInt() <= 351);
    }

    private static List<String> kinds(JsonObject film) {
        List<String> kinds = new ArrayList<>();
        film.getAsJsonArray("actors").forEach(actor -> kinds.add(actor.getAsJsonObject().get("kind").getAsString()));
        return kinds;
    }

    @Test
    public void neverFilmsAnotherPlayer() throws Exception {
        var recorder = new KillcamRecorder(new int[]{BOSS});
        NPC theirs = person(NPC.class, "Theirs", OTHER_NPC, 6500, () -> stranger);
        npcs.addAll(List.of(boss, theirs));
        shots.addAll(List.of(shot(stranger, boss), shot(boss, stranger), shot(me, stranger), shot(stranger, me), shot(boss, me)));
        myTarget = boss;
        film(recorder, 60);
        recorder.hit(stranger, fake(Hitsplat.class, Map.of()), cycle);
        recorder.died(boss, cycle);
        JsonObject film = header(recorder.take().encode(new Gson()));
        assertEquals(List.of("player", "boss", "shot"), kinds(film));
        assertEquals(0, film.getAsJsonArray("hits").size());
        assertFalse(film.toString().contains("Stranger"));
        assertFalse("not even your own name", film.toString().contains("\"Me\""));
    }

    @Test
    public void aLongFightKeepsItsLastProjectiles() throws Exception {
        var recorder = new KillcamRecorder(new int[]{BOSS});
        npcs.add(boss);
        myTarget = boss;
        for (int i = 0; i < 260; i++) {
            shots.clear();
            shots.add(shot(me, boss));
            film(recorder, 5);
        }
        npcs.add(person(NPC.class, "Late", OTHER_NPC, 6500, () -> me));
        film(recorder, 5);
        recorder.died(boss, cycle);
        JsonObject film = header(recorder.take().encode(new Gson()));
        assertEquals(200, kinds(film).size());
        assertTrue(kinds(film).containsAll(List.of("player", "boss", "npc", "shot")));
        int last = 0;
        for (var actor : film.getAsJsonArray("actors"))
            if (actor.getAsJsonObject().get("kind").getAsString().equals("shot")) last = Math.max(last, actor.getAsJsonObject().get("to").getAsInt());
        assertTrue(film.get("kill").getAsInt() - last < 10);
    }

    @Test
    public void aLongFightLeavesRoomForTheDeathAndItsLastHits() throws Exception {
        var recorder = new KillcamRecorder(new int[]{BOSS});
        npcs.add(boss);
        myTarget = boss;
        everyPoseNew = true;
        film(recorder, 1300);
        for (int i = 0; i < 3200; i++) recorder.hit(boss, hit(i, true), cycle);
        recorder.died(boss, cycle);
        film(recorder, 20);
        KillcamClip clip = recorder.take();
        JsonObject film = header(clip.encode(new Gson()));
        var poses = film.getAsJsonArray("actors").get(1).getAsJsonObject().getAsJsonArray("pose");
        assertEquals("the death is filmed to its end", film.get("length").getAsInt(), poses.get(poses.size() - 2).getAsInt());
        var hits = film.getAsJsonArray("hits");
        assertEquals(3000, hits.size());
        assertEquals("the last hit is kept", 3199, hits.get(2999).getAsJsonArray().get(2).getAsInt());
        assertTrue(film.getAsJsonArray("poses").size() <= 1200);
    }

    @Test
    public void aFilmThatIsTooBigKeepsItsEnd() throws Exception {
        var clip = new KillcamClip();
        var random = new java.util.Random(1);
        var boss = new KillcamClip.Actor("npc", 1, 1, "Boss", 0);
        boss.boss = true;
        clip.actors.add(boss);
        int[] faces = {0, 1, 2}, colors = {1, 1, 1};
        var mesh = new KillcamClip.Mesh(2000, faces, colors, null);
        for (int i = 0; i < 700; i++) {
            short[] points = new short[6000];
            for (int at = 0; at < points.length; at++) points[at] = (short) random.nextInt();
            boss.pose.add(i * 10, clip.pose(mesh, points));
        }
        boss.move.add(0, 0, 0, 0, 0);
        clip.end = boss.to = 7000;
        clip.killedAt = 6900;
        assertTrue(clip.encode(new Gson()).length > KillcamClip.MAX_BYTES);
        byte[] small = clip.fitting(new Gson(), true);
        assertTrue(small.length <= KillcamClip.MAX_BYTES);
        JsonObject film = header(small);
        int length = film.get("length").getAsInt();
        assertTrue("as much as fits: " + length, length >= KillcamClip.SHORTEST && length < 7000);
        assertEquals("the kill and what follows stay", 100, length - film.get("kill").getAsInt());
        clip.killedAt = -1; // A film with a bingo proof doesn't have to end in a kill.
        assertTrue(clip.fitting(new Gson(), true).length <= KillcamClip.MAX_BYTES);
        assertTrue("shapes of the part left out are gone", film.getAsJsonArray("poses").size() <= length / 10 + 2);
    }

    @Test
    public void filmsThePlayersThrallAndWhatTheBossThrowsAtTheGround() throws Exception {
        NPC thrall = person(NPC.class, "Greater ghost", 10880, 6500, () -> boss);
        NPC another = person(NPC.class, "Someone's ghost", 10880, 6500, () -> boss);
        myTarget = boss;
        for (int around = 0; around < 3; around++) { // No thrall of their own, their own, and someone else's beside it.
            npcs.clear();
            npcs.addAll(around == 2 ? List.of(boss, thrall, another) : List.of(boss, thrall));
            thralls = around > 0;
            shots.clear();
            var recorder = new KillcamRecorder(new int[]{BOSS});
            film(recorder, 20);
            shots.add(shot(boss, null));
            shots.add(shot(another, null));
            film(recorder, 20);
            recorder.died(boss, cycle);
            assertEquals(around == 1 ? List.of("player", "boss", "npc", "shot") : List.of("player", "boss", "shot"),
                kinds(header(recorder.take().encode(new Gson()))));
        }
    }

    private GraphicsObject effect(int x, int start) {
        return fake(GraphicsObject.class, Map.of("getLocation", () -> new LocalPoint(x, 6400, -1), "getStartCycle", () -> start,
            "getAnimationFrame", () -> cycle % 2, "getModel", () -> triangle(cycle % 2 + 300)));
    }

    @Test
    public void filmsEffectsOnTheGroundAndThePrayerAboveTheBoss() throws Exception {
        var recorder = new KillcamRecorder(new int[]{BOSS});
        npcs.add(boss);
        myTarget = boss;
        film(recorder, 10);
        effects.addAll(List.of(effect(6500, 0), effect(6400 + 128 * 20, 0), effect(6500, Integer.MAX_VALUE))); // Near, far away and not there yet.
        prayer = 2;
        film(recorder, 10);
        prayer = -1;
        film(recorder, 10);
        recorder.died(boss, cycle);
        KillcamClip clip = recorder.take();
        JsonObject film = header(clip.encode(new Gson()));
        assertEquals(List.of("player", "boss", "shot"), kinds(film));
        assertEquals("[10,2,20,-1]", film.getAsJsonArray("actors").get(1).getAsJsonObject().get("over").toString());
        assertFalse(film.getAsJsonArray("actors").get(0).getAsJsonObject().has("over"));
        assertTrue("it moves", film.getAsJsonArray("actors").get(2).getAsJsonObject().getAsJsonArray("pose").size() >= 40);
        JsonObject plain = header(clip.encode(new Gson(), false));
        assertFalse(plain.getAsJsonArray("actors").get(1).getAsJsonObject().has("over"));
        assertFalse(plain.has("pictures") || plain.has("painted"));
    }

    @Test
    public void theCameraIsFilmedAndTroubleWithTheScreenLeavesTheFight() throws Exception {
        for (boolean broken : new boolean[]{false, true}) {
            cycle = 5000;
            screenBroken = broken;
            var recorder = new KillcamRecorder(new int[]{BOSS});
            npcs.clear();
            npcs.add(boss);
            myTarget = boss;
            film(recorder, 40);
            recorder.clicked(client, net.runelite.api.MenuAction.CC_OP);
            recorder.died(boss, cycle);
            JsonObject film = header(recorder.take().encode(new Gson()));
            assertEquals(!broken, film.has("screen"));
            assertEquals(List.of("player", "boss"), kinds(film));
        }
    }

    @Test
    public void aTexturedFaceKeepsItsPicture() throws Exception {
        var recorder = new KillcamRecorder(new int[]{BOSS});
        npcs.add(boss);
        myTarget = boss;
        textured = true;
        film(recorder, 10);
        recorder.died(boss, cycle);
        KillcamClip clip = recorder.take();
        JsonObject film = header(clip.encode(new Gson()));
        assertEquals("[[128,0,-2]]", film.get("pictures").toString());
        assertEquals(0, clip.pictures.get(0).pixels[0]);
        assertEquals((short) (0x8000 | 31 << 10), clip.pictures.get(0).pixels[1]);
        KillcamClip.Mesh mesh = clip.meshes.get(film.getAsJsonArray("painted").get(0).getAsJsonArray().get(0).getAsInt());
        assertArrayEquals("the picture lies over the face", new short[]{0, 0, 1024, 0, 0, 1024}, mesh.spots);
        assertEquals(new Gson().toJsonTree(clip.meshes.size()), new Gson().toJsonTree(header(clip.encode(new Gson(), false)).getAsJsonArray("meshes").size()));
    }

    @Test
    public void troubleStopsTheFilmAndNothingElse() {
        var recorder = new KillcamRecorder(new int[]{BOSS});
        npcs.add(boss);
        myTarget = boss;
        film(recorder, 10);
        modelsBroken = true;
        npcs.add(person(NPC.class, "Late", OTHER_NPC, 6500, () -> me));
        film(recorder, 10);
        recorder.died(boss, cycle);
        assertNull(recorder.take());
    }

    // The format ----------------------------------------------------------------------------------------
    @Test
    public void theSameShapeIsStoredOnce() {
        var clip = new KillcamClip();
        short[] stand = {0, 1, 2, 3, 4, 5, 6, 7, 8}, step = {0, 1, 2, 3, 4, 5, 6, 7, 9};
        assertEquals(0, clip.pose(mesh(1), stand));
        assertEquals(1, clip.pose(mesh(1), step));
        assertEquals(0, clip.pose(mesh(1), stand.clone()));
        assertEquals(2, clip.pose(mesh(2), stand));
        assertEquals(2, clip.meshes.size());
        assertEquals(-1, clip.pose(mesh(1), new short[3]));
    }

    private static KillcamClip.Mesh mesh(int color) {
        return new KillcamClip.Mesh(3, new int[]{0, 1, 2}, new int[]{color, color, color}, null);
    }

    @Test
    public void ofALongFightTheEndIsKept() throws Exception {
        var clip = new KillcamClip();
        int pose = clip.pose(mesh(1), new short[9]);
        for (String kind : new String[]{"player", "gone", "npc"}) {
            var actor = new KillcamClip.Actor(kind, 1, 1, "", 0);
            actor.move.add(0, 1, 2, 3, 4);
            actor.pose.add(0, pose);
            actor.to = kind.equals("gone") ? 100 : KillcamClip.MAX_CYCLES + 500;
            actor.boss = kind.equals("npc");
            clip.actors.add(actor);
        }
        clip.you.add(0, 99, 99, 70, 70, 100, -1);
        clip.worn(0, List.of(1, 1));
        clip.worn(300, List.of(2, 1));
        clip.hits.add(new int[]{50, 1, 9, 16});
        clip.hits.add(new int[]{600, 2, 8, 16});
        clip.end = KillcamClip.MAX_CYCLES + 500;
        clip.killedAt = clip.end - 150;
        JsonObject film = header(clip.encode(new Gson()));
        assertEquals(KillcamClip.MAX_CYCLES, film.get("length").getAsInt());
        assertEquals(KillcamClip.MAX_CYCLES - 150, film.get("kill").getAsInt());
        assertEquals(List.of("player", "boss"), kinds(film));
        assertEquals("[[100,1,8,16]]", film.get("hits").toString());
        assertEquals("[[0,[2,1]]]", film.get("worn").toString());
        assertEquals("[0,99,99,70,70,100,-1]", film.get("you").toString());
    }

    // An attempt with a killcam -------------------------------------------------------------------------
    private boolean oldWebsite;
    private String killQuery;

    private List<String> attempt(boolean killcam, String wanted) throws Exception {
        String previousSite = BingoApiClient.site();
        if (!SoulrendBuild.STAGING_ONLY) BingoApiClient.useDevSite(BingoApiClient.STAGING_SITE);
        List<String> sent = new ArrayList<>();
        String acknowledged = "{\"attempt_id\":7,\"attempt_number\":1,\"next_sequence\":%d,\"status\":\"%s\",\"provisional_gp\":0,\"ranking_enabled\":false%s}";
        Deque<String> replies = new ArrayDeque<>(Arrays.asList(
            "{\"ranking_enabled\":false,\"pilots\":[{\"pilot_id\":5,\"name\":\"Test\",\"boss\":\"Cow\",\"character\":\"me\","
                + "\"boss_adapter\":{\"npc_ids\":[" + BOSS + "],\"kill_count_label\":\"\"}}]}",
            "{\"ranking_enabled\":false,\"prices\":{},\"allowlist\":false,\"equipment_split\":true}", "{\"ranking_enabled\":false}",
            String.format(acknowledged, 0, "capturing", ""), String.format(acknowledged, 5, "capturing", ""),
            String.format(acknowledged, 7, "capturing", ""),
            String.format(acknowledged, 7, "sealed", ",\"verification\":\"pending\",\"scored_gp\":5" + wanted), "{\"saved\":true}"));
        OkHttpClient website = new OkHttpClient.Builder().addInterceptor(chain -> {
            Buffer body = new Buffer();
            chain.request().body().writeTo(body);
            if (chain.request().url().encodedPath().equals("/api/runelite/v1/lower-the-better/attempts/7/killcam")) {
                boolean extras;
                try { extras = header(body.readByteArray()).has("pictures"); }
                catch (Exception e) { throw new AssertionError(e); }
                sent.add(extras ? "killcam" : "plain killcam");
                if (extras && oldWebsite)
                    return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(400).message("Bad")
                        .body(ResponseBody.create(MediaType.get("application/json"), "{}")).build();
            } else {
                String action = new Gson().fromJson(body.readUtf8(), JsonObject.class).get("action").getAsString();
                if (action.equals("kill")) killQuery = chain.request().url().query();
                sent.add(action);
            }
            String reply = replies.poll();
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(reply == null ? 500 : 200).message("OK")
                .body(ResponseBody.create(MediaType.get("application/json"), reply == null ? "{}" : reply)).build();
        }).build();
        try {
            var api = new BingoApiClient(new Gson(), website);
            api.configure("token-1");
            api.setCurrentRsn("Me");
            api.setAccountHash(42L);
            var controller = new BudgetPilotController(api, Runnable::run, () -> true, () -> killcam);
            npcs.add(boss);
            for (int i = 0; i < 400; i++) {
                cycle++;
                controller.clientTick(client);
                if (i == 200) myTarget = boss;
                if (i == 230) controller.hitsplat(client, boss, hit(3, true));
                if (i == 250) controller.npcDied(boss, tick, cycle);
                if (i == 280) npcs.remove(boss);
                if (i % 30 == 0) {
                    controller.tick(client);
                    tick++;
                }
            }
            assertFalse(controller.status(), controller.active());
            return sent;
        } finally {
            if (!SoulrendBuild.STAGING_ONLY) BingoApiClient.useDevSite(previousSite);
        }
    }

    @Test
    public void theKillcamFollowsAnAcceptedKillThatTheWebsiteWants() throws Exception {
        assertEquals(List.of("discover", "preview", "activate", "begin", "append", "append", "kill", "killcam", "discover"), attempt(true, ",\"killcam_wanted\":true"));
        assertEquals("the website can say that a film follows", "filming=1", killQuery);
    }

    @Test
    public void aWebsiteThatDoesNotKnowTheExtrasGetsTheFilmWithoutThem() throws Exception {
        oldWebsite = true;
        List<String> sent = attempt(true, ",\"killcam_wanted\":true");
        assertEquals(List.of("killcam", "plain killcam", "discover"), sent.subList(sent.size() - 3, sent.size()));
    }

    @Test
    public void noKillcamWhenNotChosen() throws Exception {
        assertFalse(attempt(false, ",\"killcam_wanted\":true").contains("killcam"));
        assertNull(killQuery);
    }

    @Test
    public void aDearerKillIsNotSent() throws Exception {
        assertFalse(attempt(true, ",\"killcam_wanted\":false").contains("killcam"));
        assertFalse(attempt(true, "").contains("killcam"));
    }

    // Bingo proofs --------------------------------------------------------------------------------------
    private final List<String> sent = new ArrayList<>();
    private final ProofKillcams proofs = new ProofKillcams((event, capture, session, clip) -> {
        try { sent.add(event + ":" + capture + ":" + kinds(header(clip.encode(new Gson())))); }
        catch (Exception e) { throw new AssertionError(e); }
    }, Runnable::run);

    private void play(int cycles, boolean on) {
        for (int i = 0; i < cycles; i++) {
            cycle++;
            proofs.clientTick(client, on);
        }
    }

    private void proof(String capture, String kind, String source) {
        var proof = new PendingSubmissionStore.PendingSubmission();
        proof.runeliteCaptureId = capture;
        proof.evidenceKind = kind;
        proof.evidenceSource = source;
        proofs.captured(client, List.of(proof));
    }

    private void fight(NPC npc) {
        npcs.add(npc);
        myTarget = npc;
        play(50, true);
        proofs.died(client, npc);
        npcs.remove(npc);
        myTarget = null;
    }

    @Test
    public void aProofGetsTheFightThatJustEndedOnceTheWebsiteTookIt() {
        npcs.add(boss);
        myTarget = boss;
        play(50, true);
        proofs.died(client, boss);
        play(120, true);
        proof("a", "drop", "npc");
        assertTrue(proofs.filmed("a"));
        assertFalse(proofs.filmed("other"));
        proofs.accepted(4, "a", "s");
        play(1, true);
        assertTrue("still filming the death", sent.isEmpty());
        npcs.remove(boss);
        play(1, true);
        assertEquals(List.of("4:a:[player, boss]"), sent);
        proofs.accepted(5, "a", "s"); // The same drop in a second bingo.
        assertEquals("5:a:[player, boss]", sent.get(1));
    }

    @Test
    public void theNextFightDoesNotReplaceTheOneOfTheProof() {
        fight(boss);
        proof("a", "npc_kill", "");
        NPC next = person(NPC.class, "Next", OTHER_NPC, 6500, () -> me);
        fight(next);
        proof("b", "npc_kill", "");
        play(200, true);
        proofs.accepted(4, "a", "s");
        proofs.accepted(4, "b", "s");
        assertEquals(List.of("4:a:[player, boss]", "4:b:[player, boss]"), sent);
    }

    @Test
    public void lootThatArrivesJustBeforeTheDeathStillFindsItsFight() {
        npcs.add(boss);
        myTarget = boss;
        play(50, true);
        proof("a", "item_pool", "npc");
        play(5, true);
        proofs.died(client, boss);
        play(310, true);
        proofs.accepted(4, "a", "s");
        assertEquals(1, sent.size());
    }

    @Test
    public void nothingIsSentForAProofWithoutAFightOrWithTheSettingOff() {
        fight(boss);
        proof("a", "drop", "pickpocket");
        proof("b", "gain", "Fishing");
        play(600, true);
        proof("c", "drop", "npc"); // Long after the fight.
        for (String capture : new String[]{"a", "b", "c"}) proofs.accepted(4, capture, "s");
        play(4000, false);
        npcs.add(boss);
        myTarget = boss;
        play(50, false);
        proofs.died(client, boss);
        proof("d", "npc_kill", "");
        proofs.accepted(4, "d", "s");
        play(700, false);
        assertTrue(sent.toString(), sent.isEmpty());
    }

    @Test
    public void afterAFightThatCouldNotBeFilmedTheNextOneIs() {
        npcs.add(boss);
        myTarget = boss;
        modelsBroken = true;
        play(5, true);
        modelsBroken = false;
        play(3100, true);
        proofs.died(client, boss);
        proof("a", "npc_kill", "");
        play(310, true);
        proofs.accepted(4, "a", "s");
        assertEquals(1, sent.size());
    }

    @Test
    public void aWonFightIsStillSentAfterLoggingOut() {
        fight(boss);
        proof("a", "clog", "");
        proofs.stop();
        proofs.accepted(4, "a", "s");
        assertEquals(1, sent.size());
    }
}
