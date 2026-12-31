package com.soulrend;

import net.runelite.api.Client;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.Player;
import net.runelite.api.coords.WorldPoint;

/**
 * Hide &amp; Seek: a seeker standing next to a hider gets a "Found" option on that player. The option only
 * exists in RuneLite and does nothing in the game itself.
 */
final class HideSeekGame implements HuntGame {
	static final int REACH = 2;
	private final Client client;
	private final Reports reports;
	private HuntRound round;

	HideSeekGame(Client client, Reports reports) {
		this.client = client;
		this.reports = reports;
	}

	@Override public String type() { return "hide_seek"; }
	@Override public void roundChanged(HuntRound next) { round = next; }

	@Override public String tip(boolean hider) {
		return hider ? "Find a spot and stay there." : "Stand next to a hider, right-click them and choose Found.";
	}

	@Override public void menuOpened(MenuEntry[] entries) {
		if (round == null || !round.mayFind()) return;
		var offered = new java.util.HashSet<Long>();
		for (MenuEntry entry : entries) {
			Player player = entry.getPlayer();
			HuntRound.Player hider = reachable(player);
			if (hider == null || !offered.add(hider.id)) continue;
			client.getMenu().createMenuEntry(-1).setOption("Found").setTarget(entry.getTarget())
				.setType(MenuAction.RUNELITE).onClick(clicked -> {
					// Either of them may have walked away while the menu was open.
					if (reachable(player) != null) reports.reportFind(hider.id);
				});
		}
	}

	/** The hider this player is, when close enough and in the right place. */
	private HuntRound.Player reachable(Player player) {
		Player me = client.getLocalPlayer();
		if (round == null || player == null || me == null || player == me) return null;
		HuntRound.Player hider = round.target(player.getName());
		WorldPoint here = me.getWorldLocation(), there = player.getWorldLocation();
		if (hider == null || here == null || there == null || here.distanceTo(there) > REACH) return null;
		return round.placeWarning(client.getWorld(), here).isEmpty() ? hider : null;
	}
}
