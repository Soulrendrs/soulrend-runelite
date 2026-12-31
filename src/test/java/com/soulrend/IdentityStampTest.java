package com.soulrend;

import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.events.GameStateChanged;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The first request must carry both halves of identity or roster-first linking falls back to review. */
public class IdentityStampTest
{
	@Test
	public void waitsForBothRsnAndAccountHash()
	{
		assertFalse(SoulrendPlugin.identityReady(null, 42L));
		assertFalse(SoulrendPlugin.identityReady("", 42L));
		assertFalse(SoulrendPlugin.identityReady("Hells Taco", -1L));
		// The client's placeholder before the real name arrives.
		assertFalse(SoulrendPlugin.identityReady("#Player1281", 42L));
		assertTrue(SoulrendPlugin.identityReady("Hells Taco", 42L));
	}

	@Test
	public void spotsAnInGameRenameButNotAMissingName()
	{
		assertTrue(SoulrendPlugin.renamedMidSession("1BM", "LEARNING TOB"));
		assertFalse(SoulrendPlugin.renamedMidSession("Hells Taco", "hells_taco"));
		assertFalse(SoulrendPlugin.renamedMidSession(null, "Hells Taco"));
		assertFalse(SoulrendPlugin.renamedMidSession("Hells Taco", null));
	}

	/** A hop clears the tile rules, and only a new stamp loads them again at once. */
	@Test
	public void loadsTheTilesAgainRightAfterAHopOrALostConnection()
	{
		for (var gone : new GameState[]{GameState.HOPPING, GameState.CONNECTION_LOST})
		{
			var plugin = new SoulrendPlugin();
			plugin.client = (Client) java.lang.reflect.Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[]{Client.class},
				(self, method, args) -> method.getName().equals("getGameState") ? GameState.LOGGED_IN : method.getReturnType() == int.class ? (Object) 0 : null);
			plugin.statsUnsettled = true;
			plugin.identityStamped = true;
			change(plugin, GameState.LOADING);
			change(plugin, GameState.LOGGED_IN);
			assertFalse("walking into a new area is no reason", plugin.identityStampPending);
			change(plugin, gone);
			change(plugin, GameState.LOGGED_IN);
			assertTrue(gone.name(), plugin.identityStampPending);
		}
	}

	private static void change(SoulrendPlugin plugin, GameState state)
	{
		var event = new GameStateChanged();
		event.setGameState(state);
		plugin.onGameStateChanged(event);
	}
}
