package com.soulrend;

import com.soulrend.overhaul.EventType;
import java.util.ArrayList;
import java.util.Locale;

/** The card after a first or cheaper Lower the Better kill: the boss, what it cost and how it compares. */
final class KillReceipt {
	private KillReceipt() {}

	static BingoBannerQueue.Card card(long id, BudgetPilotController.KillResult kill, Runnable onShown) {
		var card = new BingoBannerQueue.Card("kill:" + id, gp(kill.gp), kill.event, "", false, onShown, 0, bossIcon(kill.boss), null);
		card.about = EventType.LOWER_THE_BETTER;
		card.source = "Lower the Better | " + kill.boss;
		card.heading = kill.leader >= 0 && kill.gp < kill.leader ? "Cheapest kill of the event!"
			: kill.best < 0 ? "Your first kill!" : "New personal best!";
		var badges = new ArrayList<BingoBannerQueue.Badge>();
		if (kill.best >= 0) badges.add(new BingoBannerQueue.Badge(BingoBannerQueue.Badge.Kind.CHEAPER, gp(kill.best - kill.gp) + " cheaper"));
		if (!kill.verified) badges.add(new BingoBannerQueue.Badge(BingoBannerQueue.Badge.Kind.TIME, "Staff check"));
		card.badges = badges;
		return card;
	}

	/** The website's picture of a boss: its names are the readable form of its keys. Without one the card shows the event type. */
	static String bossIcon(String boss) {
		return "/runescape-assets/metric-icon/" + boss.toLowerCase(Locale.ROOT).replace("'", "").replaceAll("[^a-z0-9]+", "_") + "/";
	}

	/** The same news for the chatbox. */
	static String chat(BudgetPilotController.KillResult kill) {
		return card(0, kill, () -> { }).heading + " " + gp(kill.gp) + ", " + kill.boss + "."
			+ (kill.best < 0 ? "" : " " + gp(kill.best - kill.gp) + " under your best.")
			+ (kill.verified ? "" : " Staff still check it.");
	}

	private static String gp(long amount) { return String.format(Locale.ROOT, "%,d gp", amount); }
}
