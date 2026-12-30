package com.soulrend;

import java.util.Locale;

/** The card after a Lower the Better kill that counted: what it cost, what cost most, and how it compares. */
final class KillReceipt {
	private KillReceipt() {}

	static BingoBannerQueue.Card card(long id, BudgetPilotController.KillResult kill, Runnable onShown) {
		var most = kill.charges.isEmpty() ? null : kill.charges.get(0);
		var card = new BingoBannerQueue.Card("kill:" + id, gp(kill.gp) + ", " + kill.boss, kill.event,
			most == null || most.gp <= 0 ? "Nothing was used up"
				: "Most expensive: " + most.name + (most.quantity > 1 ? " x " + number(most.quantity) : "") + ", " + gp(most.gp),
			false, onShown, most == null ? 0 : most.item, null, null);
		card.source = "Lower the Better";
		card.heading = kill.leader >= 0 && kill.gp < kill.leader ? "Cheapest kill of the event!"
			: kill.best < 0 ? "Your first kill!" : kill.gp < kill.best ? "New personal best!" : "Kill counted";
		String compared = kill.best < 0 ? "" : kill.gp == kill.best ? "Same as your best. "
			: gp(Math.abs(kill.gp - kill.best)) + (kill.gp < kill.best ? " under" : " over") + " your best. ";
		card.note = (compared + (kill.verified ? "" : "Staff still check it.")).trim();
		return card;
	}

	/** The same news for the chatbox. */
	static String chat(BudgetPilotController.KillResult kill) {
		var card = card(0, kill, () -> { });
		return card.heading + (card.heading.endsWith("!") ? " " : ": ") + card.objective + "."
			+ (card.note.isEmpty() ? "" : " " + card.note);
	}

	private static String gp(long amount) { return number(amount) + " gp"; }

	private static String number(long amount) { return String.format(Locale.ROOT, "%,d", amount); }
}
