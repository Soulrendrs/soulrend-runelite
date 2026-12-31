package com.soulrend;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.TileItem;
import net.runelite.api.WorldType;
import net.runelite.client.game.ItemStack;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class NeededItemsTest {
	private final List<String> told = new ArrayList<>();

	private NeededItems items(boolean screenshots) {
		var client = (Client) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Client.class},
			(proxy, method, args) -> "getWorldType".equals(method.getName()) ? EnumSet.noneOf(WorldType.class) : 0);
		var config = new SoulrendConfig() {
			@Override public boolean automaticEvidence() { return screenshots; }
		};
		return new NeededItems(client, config, null, () -> Map.of(1, "tile", 2, "tile"), told::add) {
			@Override boolean isNeeded(int itemId) { return itemId < 3; }
			@Override String name(int itemId) { return "item " + itemId; }
		};
	}

	@Test public void theGroundIsOnlyMarkedWhileScreenshotsAreOff() {
		assertTrue("the inventory still glows", items(true).on());
		assertEquals(false, items(true).onGround());
		assertEquals(true, items(false).onGround());
	}

	@Test public void somethingAppearingOnTheGroundSaysNothing() {
		for (int owner : new int[]{TileItem.OWNERSHIP_SELF, TileItem.OWNERSHIP_OTHER, TileItem.OWNERSHIP_NONE}) {
			var item = (TileItem) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{TileItem.class},
				(proxy, method, args) -> "getOwnership".equals(method.getName()) ? owner : 1);
			items(true).spawned(null, item);
		}
		assertEquals(List.of(), told);
	}

	@Test public void lootFromYourOwnKillIsNamedOnce() {
		var needed = items(true);
		needed.looted(List.of(new ItemStack(3, 1)));
		assertEquals(List.of(), told);
		needed.looted(List.of(new ItemStack(1, 1), new ItemStack(3, 5), new ItemStack(2, 1), new ItemStack(1, 1)));
		needed.looted(List.of(new ItemStack(1, 1)));
		assertEquals(List.of("item 1, item 2"), told);
	}
}
