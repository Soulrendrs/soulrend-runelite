package com.soulrend;

import com.soulrend.overhaul.EventType;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayPosition;

/** Role, clock, latest hint and warnings of the round this player is in. Never reads the network while rendering. */
final class HuntOverlay extends Overlay {
	private final HuntClient hunts;

	HuntOverlay(HuntClient hunts) {
		this.hunts = hunts;
		setPosition(OverlayPosition.TOP_LEFT);
	}

	@Override public Dimension render(Graphics2D graphics) {
		HuntRound round = hunts.round();
		if (round == null || round.me == null) return null;
		if (round.finished()) {
			long next = round.secondsToNext(System.currentTimeMillis());
			if (next < 0) return null;
			var card = nextRound(round, next);
			card.paint(graphics);
			return new Dimension(ScreenCard.WIDTH, card.height(graphics));
		}
		HuntGame game = hunts.game();
		var card = card(round, game == null ? null : game.picture(round), hunts.place().isEmpty() ? hunts.notice() : hunts.place(),
			hunts.guessesLeft(), round.secondsLeft(System.currentTimeMillis()));
		card.paint(graphics);
		return new Dimension(ScreenCard.WIDTH, card.height(graphics));
	}

	/** Between two rounds that start by themselves. */
	static ScreenCard nextRound(HuntRound round, long left) {
		String place = round.round.next_area_name;
		return new ScreenCard(BingoCompletionCard.eventPicture(EventType.of(round.event.type)), "Next round",
			Ui.plainText(place == null || place.isEmpty() ? round.event.name : "In " + place), BingoCompletionCard.GOLD, BingoCompletionCard.EVIDENCE)
			.row("Starts in", left == 0 ? "now" : HuntPanel.clock(left), BingoCompletionCard.GOLD, true);
	}

	/** The one thing to do while the others hide or you do, or "" once the seeking has started. */
	private static String toDo(HuntRound round) {
		if (!round.hiding() || round.me == null) return "";
		if (!round.hider()) return "Don't walk around. Wait in your house (POH).";
		return round.me.ready == null ? "" : round.me.ready ? "You're ready. Stay in your spot."
			: (round.where().isEmpty() ? "" : round.where() + ". ") + "In your spot? Press I'm ready in the side panel.";
	}

	/** What this player does in this round. A found hider who joins the seekers seeks. */
	static String role(HuntRound round) {
		return round.me == null ? "You are not in this round" : round.out() ? "You were found"
			: round.hider() && !(round.me.can_seek && round.seeking()) ? "You hide" : "You seek";
	}

	/** @param guesses wrong guesses left, or -1 without a limit
	 *  @param left seconds on the clock, or -1 when it doesn't run */
	static ScreenCard card(HuntRound round, javax.swing.Icon picture, String warning, int guesses, long left) {
		boolean seeks = round.mayFind(), empty = seeks && guesses == 0;
		var hint = seeks && !round.hints.isEmpty() ? round.hints.get(round.hints.size() - 1) : null;
		String todo = toDo(round);
		String line = !warning.isEmpty() ? warning : empty ? "Out of guesses" : seeks && round.waiting() ? "Your find is being checked"
			: seeks && round.nobodyOnline() ? "The hiders are logged out right now"
			: hint != null ? (hint.about == null || hint.about.isEmpty() ? "" : hint.about + ": ") + hint.text
			: !todo.isEmpty() ? todo : round.where().isEmpty() ? "Round " + round.round.number : round.where();
		Color accent = !warning.isEmpty() || empty ? BingoCompletionCard.RED
			: seeks || !round.hider() ? BingoCompletionCard.GOLD : BingoCompletionCard.MINT;
		var card = new ScreenCard(picture != null ? picture : BingoCompletionCard.eventPicture(EventType.of(round.event.type)),
			role(round), Ui.plainText(line), accent,
			accent == BingoCompletionCard.RED ? accent : hint != null && line.endsWith(hint.text) ? BingoCompletionCard.PARCHMENT : BingoCompletionCard.EVIDENCE);
		card.row(HuntPanel.phase(round), left < 0 ? "" : HuntPanel.clock(left),
			left >= 0 && left <= 10 ? BingoCompletionCard.RED : accent == BingoCompletionCard.RED ? BingoCompletionCard.PARCHMENT : accent, true);
		if (round.seeking()) card.row("Hiders left", String.valueOf(round.hidden().count()), BingoCompletionCard.PARCHMENT, false);
		if (seeks && guesses >= 0) card.row("Guesses left", String.valueOf(guesses),
			guesses == 0 ? BingoCompletionCard.RED : BingoCompletionCard.PARCHMENT, false);
		return card;
	}
}
