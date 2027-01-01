package com.soulrend;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import net.runelite.api.*;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;
import static org.junit.Assert.*;

public class PropDisguisesTest {
    private final List<Player> players = new ArrayList<>();
    private final List<String> guesses = new ArrayList<>();
    private final List<RuneLiteObject> objects = new ArrayList<>();
    private final SpritePixels[] dots = new SpritePixels[7];
    private final SpritePixels dot = fake(SpritePixels.class, Map.of());
    private int wilderness, cycle;
    private Point mouse = new Point(-1, -1);
    private boolean modelLoaded = true;
    private EnumSet<WorldType> worldType = EnumSet.of(WorldType.MEMBERS);

    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, Map<String, Object> answers) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) -> {
            switch (method.getName()) {
                case "equals": return self == args[0];
                case "hashCode": return System.identityHashCode(self);
                case "toString": return type.getSimpleName();
                default:
            }
            Object answer = answers.get(method.getName());
            if (answer != null) return answer;
            if (type.isAssignableFrom(method.getReturnType()) || method.getReturnType() == Mesh.class) return self;
            Class<?> result = method.getReturnType();
            if (result == boolean.class) return false;
            if (result == int.class) return 0;
            if (result == float.class) return 0f;
            return null;
        });
    }

    private final WorldView world = (WorldView) Proxy.newProxyInstance(WorldView.class.getClassLoader(),
        new Class<?>[]{WorldView.class}, (self, method, args) -> {
            if (method.getName().equals("players")) return fakePlayers();
            return method.getReturnType() == int.class ? 0 : method.getReturnType() == boolean.class ? false : null;
        });

    @SuppressWarnings("unchecked")
    private IndexedObjectSet<Player> fakePlayers() {
        return (IndexedObjectSet<Player>) Proxy.newProxyInstance(IndexedObjectSet.class.getClassLoader(),
            new Class<?>[]{IndexedObjectSet.class}, (self, method, args) ->
                method.getName().equals("iterator") ? new ArrayList<>(players).iterator() : null);
    }

    private final Client client = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(),
        new Class<?>[]{Client.class}, (self, method, args) -> {
            switch (method.getName()) {
                case "getGameState": return GameState.LOGGED_IN;
                case "getWorldType": return worldType;
                case "getVarbitValue": return wilderness;
                case "getTopLevelWorldView": return world;
                case "getMapDots": return dots;
                case "createSpritePixels": return fake(SpritePixels.class, Map.of());
                case "loadModelData":
                    return modelLoaded ? fake(ModelData.class, Map.of("light", fake(Model.class, Map.of("getAABB", fake(AABB.class, Map.of()))))) : null;
                case "createRuneLiteObject":
                    RuneLiteObject object = new RuneLiteObject((Client) self);
                    objects.add(object);
                    return object;
                case "getMouseCanvasPosition": return mouse;
                case "getGameCycle": return cycle;
                default:
                    Class<?> result = method.getReturnType();
                    return result == int.class ? (Object) 0 : result == boolean.class ? false : null;
            }
        });
    private final PropDisguises props = new PropDisguises(client, guesses::add);

    private Player player(String name) {
        Player player = fake(Player.class, Map.of("getName", name, "getLocalLocation", new LocalPoint(64, 64),
            "getWorldLocation", new WorldPoint(3200, 3200, 0)));
        players.add(player);
        return player;
    }

    private static PropRound round(boolean seeking, String hider) {
        return new PropRound(seeking, Map.of(hider, new PropRound.Disguise(PropCatalog.find("crate"), 1)));
    }

    private static MenuEntry entry(MenuAction type, Player player) {
        var answers = new HashMap<String, Object>();
        answers.put("getType", type);
        if (player != null) answers.put("getPlayer", player);
        return fake(MenuEntry.class, answers);
    }

    @Test public void hidersBecomePropsAndEveryoneElseStaysVisible() {
        Player hider = player("Iron\u00a0Mike"), other = player("Someone");
        props.setRound(round(false, "iron_mike"));
        assertTrue(props.draw(hider, false));
        props.clientTick();
        assertFalse(props.draw(hider, false));
        assertTrue(props.draw(other, false));
        assertEquals(1, objects.size());
        assertEquals(512, objects.get(0).getOrientation());
        props.clientTick();
        assertEquals("the same prop is reused", 1, objects.size());
        props.stop();
        assertTrue(props.draw(hider, false));
        assertFalse(objects.get(0).isActive());
    }

    @Test public void aPlayerIsNotHiddenUntilTheModelHasLoaded() {
        Player hider = player("Mike");
        modelLoaded = false;
        props.setRound(round(true, "Mike"));
        props.clientTick();
        assertTrue(props.draw(hider, false));
        modelLoaded = true;
        props.clientTick();
        assertFalse(props.draw(hider, false));
    }

    @Test public void nobodyIsHiddenWherePlayersCanFight() {
        Player hider = player("Mike");
        props.setRound(round(true, "Mike"));
        props.clientTick();
        assertFalse(props.draw(hider, false));
        wilderness = 1;
        props.clientTick();
        assertTrue(props.draw(hider, false));
        wilderness = 0;
        worldType = EnumSet.of(WorldType.PVP);
        props.clientTick();
        assertTrue(props.draw(hider, false));
    }

    @Test public void minimapDotsGoOnlyWhileSeekingAndComeBack() {
        Arrays.fill(dots, dot);
        props.setRound(round(false, "Mike"));
        props.clientTick();
        assertSame(dot, dots[2]);
        props.setRound(round(true, "Mike"));
        props.clientTick();
        assertNotSame(dot, dots[2]);
        assertSame("item dots stay", dot, dots[0]);
        props.stop();
        for (SpritePixels each : dots) assertSame(dot, each);
    }

    @Test public void aSeekersRightClickOnTheWorldIsAGuess() {
        Player hider = player("Mike"), other = player("Other");
        props.setRound(round(true, "Mike"));
        props.clientTick();
        props.menuOpened(new MenuEntry[]{entry(MenuAction.CANCEL, null)});
        assertTrue("menus outside the world are free", guesses.isEmpty());
        props.menuOpened(new MenuEntry[]{entry(MenuAction.WALK, null), entry(MenuAction.PLAYER_FIRST_OPTION, hider)});
        props.menuOpened(new MenuEntry[]{entry(MenuAction.WALK, null), entry(MenuAction.PLAYER_FIRST_OPTION, other)});
        assertEquals(Arrays.asList("Mike", null), guesses);
    }

    @Test public void hidersNeverGuess() {
        Player hider = player("Mike");
        props.setRound(round(false, "Mike"));
        props.clientTick();
        props.menuOpened(new MenuEntry[]{entry(MenuAction.WALK, null), entry(MenuAction.PLAYER_FIRST_OPTION, hider)});
        assertTrue(guesses.isEmpty());
    }

    @Test public void catalogIsFixedAndComplete() {
        assertEquals(80, PropCatalog.ALL.size());
        assertEquals(80, new HashSet<>(Arrays.asList(PropCatalog.ALL.stream().map(p -> p.key).toArray())).size());
        for (var prop : PropCatalog.ALL) {
            assertEquals(prop.key, prop.find.length, prop.replace.length);
            assertNotNull(prop.key, prop.picture());
            assertTrue(prop.key, PropCatalog.GROUPS.containsKey(prop.group));
        }
        assertNull(PropCatalog.find("1565"));
        assertNull(PropCatalog.find(null));
    }

    // The game on a real round from the website ---------------------------------

    private boolean namesShown;
    private final List<Object> reports = new ArrayList<>();
    private final PropHuntGame game = new PropHuntGame(client, new HuntGame.Reports() {
        @Override public void reportFind(long hiderId) { reports.add(hiderId); }
        @Override public void reportMiss() { reports.add("miss"); }
        @Override public void setState(Map<String, Object> state) { reports.add(state); }
    }, Runnable::run, () -> namesShown);

    private static HuntRound website(String phase, String role, boolean canSeek, String world, String... hiders) throws Exception {
        return HuntRound.parse(new com.google.gson.Gson(), "{\"token\":\"1\",\"event\":{\"key\":\"prop_hunt:4\",\"type\":\"prop_hunt\",\"name\":\"Lost\"},"
            + "\"round\":{\"id\":7,\"number\":1,\"phase\":\"" + phase + "\",\"world\":" + world + "},"
            + "\"me\":{\"id\":1,\"role\":\"" + role + "\",\"can_seek\":" + canSeek + "},\"hints\":[],"
            + "\"players\":[" + String.join(",", hiders) + "]}", 0);
    }

    private static String hider(int id, String name, boolean found, boolean canClaim, String state) {
        return "{\"id\":" + id + ",\"name\":\"" + name + "\",\"role\":\"hider\",\"found\":" + found
            + ",\"can_claim\":" + canClaim + ",\"state\":" + state + "}";
    }

    private static final String BARREL = "{\"prop\":\"barrel\",\"turns\":3}";

    private void rightClick(Player player) {
        game.menuOpened(new MenuEntry[]{entry(MenuAction.WALK, null), entry(MenuAction.PLAYER_FIRST_OPTION, player)});
    }

    @Test public void theRoundDecidesWhoIsAProp() throws Exception {
        PropRound round = PropHuntGame.disguises(website("seeking", "seeker", true, "null",
            hider(2, "Mike", false, true, BARREL), hider(3, "Gone", true, false, BARREL),
            hider(4, "Shared", true, true, BARREL), hider(5, "Secret", false, false, "null"),
            hider(6, "Newer", false, true, "{\"prop\":\"something_new\",\"turns\":0}")));
        assertTrue(round.seeking);
        assertEquals("barrel", round.of("mike").prop.key);
        assertEquals(3, round.of("mike").turns);
        assertNull("found", round.of("Gone"));
        assertNotNull("found by someone else, still to find for me", round.of("Shared"));
        assertNull("the website hides it", round.of("Secret"));
        assertNotNull("an unknown prop never shows the player", round.of("Newer"));
        assertFalse(PropHuntGame.disguises(website("seeking", "hider", false, "null")).seeking);
        assertTrue(PropHuntGame.disguises(website("seeking", "hider", true, "null")).seeking);
        assertTrue(PropHuntGame.disguises(website("finished", "seeker", true, "null", hider(2, "Mike", false, false, BARREL))).empty());
    }

    @Test public void aRightClickReportsAFindOrAMiss() throws Exception {
        Player mike = player("Mike"), claimed = player("Claimed"), other = player("Other");
        game.roundChanged(website("seeking", "seeker", true, "0",
            hider(2, "Mike", false, true, BARREL), hider(3, "Claimed", false, false, BARREL)));
        game.clientTick();
        rightClick(mike);
        rightClick(claimed);
        rightClick(other);
        assertEquals(List.of(2L, "miss"), reports);
        game.stop();
        assertTrue(game.draw(mike, false));
    }

    @Test public void clickingOnInTheSameSpotIsOneGuess() throws Exception {
        game.roundChanged(website("seeking", "seeker", true, "0", hider(2, "Mike", false, true, BARREL)));
        Player other = player("Other");
        for (int i = 0; i < 20; i++) {
            cycle += 10;
            mouse = new Point(100 + i % 3, 100);
            rightClick(other);
        }
        assertEquals(List.of("miss"), reports);
        mouse = new Point(160, 100);
        rightClick(other);
        assertEquals("another spot counts at once", List.of("miss", "miss"), reports);
        cycle += 101;
        rightClick(other);
        assertEquals("the same spot counts again later", 3, reports.size());
    }

    @Test public void nothingIsGuessedInAnotherWorldOrWhileHiding() throws Exception {
        Player mike = player("Mike");
        for (var round : new HuntRound[]{website("seeking", "seeker", true, "420", hider(2, "Mike", false, true, BARREL)),
            website("hiding", "seeker", true, "0", hider(2, "Mike", false, false, "null"))}) {
            game.roundChanged(round);
            game.clientTick();
            rightClick(mike);
        }
        assertTrue(reports.isEmpty());
    }

    @Test public void aSeekerIsAskedToSwitchNamesOff() throws Exception {
        HuntRound seeker = website("seeking", "seeker", true, "null"), hider = website("seeking", "hider", false, "null");
        assertEquals("", game.warning(seeker));
        namesShown = true;
        assertFalse(game.warning(seeker).isEmpty());
        assertFalse("in time, before the search", game.warning(website("hiding", "seeker", false, "null")).isEmpty());
        assertEquals("a hider's own screen gives nothing away", "", game.warning(hider));
        assertEquals("", game.warning(website("finished", "seeker", true, "null")));
    }

    @Test public void onlyMarksOnOtherPlayersCount() {
        var defaults = new net.runelite.client.plugins.playerindicators.PlayerIndicatorsConfig() { };
        assertTrue("RuneLite's own defaults name clan members", SoulrendPlugin.marksPlayers(defaults));
        assertFalse(SoulrendPlugin.marksPlayers(new net.runelite.client.plugins.playerindicators.PlayerIndicatorsConfig() {
            @Override public net.runelite.client.plugins.playerindicators.PlayerNameLocation playerNamePosition() {
                return net.runelite.client.plugins.playerindicators.PlayerNameLocation.DISABLED;
            }
        }));
    }

    private static void buttons(java.awt.Container parent, Map<String, javax.swing.JButton> found) {
        for (var child : parent.getComponents()) {
            if (child instanceof javax.swing.JButton) found.put(child.getAccessibleContext().getAccessibleName(), (javax.swing.JButton) child);
            else if (child instanceof java.awt.Container) buttons((java.awt.Container) child, found);
        }
    }

    @Test public void thePickerShowsAndSendsTheDisguise() throws Exception {
        game.roundChanged(website("hiding", "hider", false, "null", hider(1, "Me", false, false, BARREL)));
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var panel = (java.awt.Container) game.panel(SidebarLook.VISUALS);
            var buttons = new HashMap<String, javax.swing.JButton>();
            buttons(panel, buttons);
            for (var prop : PropCatalog.ALL) assertNotNull(prop.name, buttons.get(prop.name));
            assertTrue(buttons.get("Barrel").isSelected());
            assertTrue("showing it sends nothing", reports.isEmpty());
            buttons.get("Statue").doClick();
            assertTrue(buttons.get("Statue").isSelected());
            assertFalse(buttons.get("Barrel").isSelected());
            buttons.get("Turn a quarter").doClick();
        });
        assertEquals(List.of(Map.of("prop", "statue", "turns", 3), Map.of("prop", "statue", "turns", 0)), reports);
    }
}
