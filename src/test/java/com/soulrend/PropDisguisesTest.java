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
    private int wilderness;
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
                case "getMouseCanvasPosition": return new Point(-1, -1);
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
        assertEquals(32, PropCatalog.ALL.size());
        assertEquals(32, new HashSet<>(Arrays.asList(PropCatalog.ALL.stream().map(p -> p.key).toArray())).size());
        for (var prop : PropCatalog.ALL) assertEquals(prop.key, prop.find.length, prop.replace.length);
        assertNull(PropCatalog.find("1565"));
        assertNull(PropCatalog.find(null));
    }
}
