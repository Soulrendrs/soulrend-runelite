package com.soulrend;

import com.google.gson.Gson;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.runelite.api.Client;
import net.runelite.api.Menu;
import net.runelite.api.MenuEntry;
import net.runelite.api.Player;
import net.runelite.api.coords.WorldPoint;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

public class HideSeekGameTest {
	private WorldPoint hiderAt = new WorldPoint(3211, 3424, 0);
	private int world = 420;
	private final List<Consumer<MenuEntry>> found = new ArrayList<>();
	private final List<Long> reported = new ArrayList<>();
	private final Player me = player("Framed", true), hider = player("Iron\u00a0Hyger", false), stranger = player("Zezima", false);
	private HideSeekGame game;

	private interface Answer { Object to(String method, Object[] args, Object self); }

	@SuppressWarnings("unchecked")
	private static <T> T fake(Class<T> type, Answer answer) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) -> {
			if (method.getName().equals("equals")) return self == args[0];
			if (method.getName().equals("hashCode")) return System.identityHashCode(self);
			Object result = answer.to(method.getName(), args, self);
			if (result != null || !method.getReturnType().isPrimitive()) return result;
			return method.getReturnType() == boolean.class ? (Object) false : (Object) 0;
		});
	}

	private Player player(String name, boolean own) {
		return fake(Player.class, (method, args, self) -> method.equals("getName") ? name
			: method.equals("getWorldLocation") ? own ? new WorldPoint(3210, 3424, 0) : hiderAt : null);
	}

	private static MenuEntry on(Player player) {
		return fake(MenuEntry.class, (method, args, self) -> method.equals("getPlayer") ? player
			: method.equals("getTarget") ? "target" : null);
	}

	@Before public void start() throws Exception {
		MenuEntry added = fake(MenuEntry.class, (method, args, self) -> {
			if (method.equals("onClick") && args != null) found.add(click(args[0]));
			return method.startsWith("set") || method.equals("onClick") ? self : null;
		});
		Menu menu = fake(Menu.class, (method, args, self) -> method.equals("createMenuEntry") ? added : null);
		Client client = fake(Client.class, (method, args, self) -> method.equals("getLocalPlayer") ? me
			: method.equals("getMenu") ? menu : method.equals("getWorld") ? world : null);
		game = new HideSeekGame(client, new HuntGame.Reports() {
			@Override public void reportFind(long id) { reported.add(id); }
			@Override public void reportMiss() { fail("Hide & Seek has no wrong guesses"); }
			@Override public void setState(Map<String, Object> state) { fail("Hide & Seek has nothing to set"); }
		});
		game.roundChanged(round("seeking"));
	}

	@SuppressWarnings("unchecked")
	private static Consumer<MenuEntry> click(Object handler) { return (Consumer<MenuEntry>) handler; }

	private static HuntRound round(String phase) throws Exception {
		return HuntRound.parse(new Gson(), "{\"token\":\"1\",\"event\":{\"key\":\"hide_seek:4\",\"type\":\"hide_seek\",\"name\":\"Lost\"},"
			+ "\"round\":{\"id\":7,\"number\":1,\"phase\":\"" + phase + "\",\"world\":420},"
			+ "\"me\":{\"id\":1,\"role\":\"seeker\",\"can_seek\":true},\"hints\":[],"
			+ "\"players\":[{\"id\":2,\"name\":\"Iron Hyger\",\"role\":\"hider\",\"can_claim\":true}]}", 0);
	}

	private void open(Player... players) {
		MenuEntry[] entries = new MenuEntry[players.length];
		for (int i = 0; i < players.length; i++) entries[i] = on(players[i]);
		game.menuOpened(entries);
	}

	@Test public void aHiderNextToYouGetsOneFoundOption() {
		open(hider, hider, stranger, null, me);
		assertEquals(1, found.size());
		assertTrue("nothing is sent by opening the menu", reported.isEmpty());
		found.get(0).accept(null);
		assertEquals(List.of(2L), reported);
	}

	@Test public void tooFarAwayOrInAnotherWorldIsNotFound() {
		hiderAt = new WorldPoint(3213, 3424, 0);
		open(hider);
		hiderAt = new WorldPoint(3211, 3424, 1);
		open(hider);
		hiderAt = new WorldPoint(3211, 3424, 0);
		world = 301;
		open(hider);
		assertTrue(found.isEmpty());
	}

	@Test public void walkingAwayWhileTheMenuIsOpenCancels() {
		open(hider);
		hiderAt = new WorldPoint(3230, 3424, 0);
		found.get(0).accept(null);
		assertTrue(reported.isEmpty());
	}

	@Test public void nothingIsOfferedWhileHidingOrAfterwards() throws Exception {
		game.roundChanged(round("hiding"));
		open(hider);
		game.stop();
		open(hider);
		assertTrue(found.isEmpty());
	}
}
