package com.soulrend;

import java.util.ArrayList;
import java.util.List;

/** Something that just happened in a round, for every game that is played in rounds. */
final class HuntNews {
	enum Kind { COUNTDOWN_TICK, ROUND_START, FOUND, YOU_WERE_FOUND, WRONG_GUESS, LAST_HIDER, ROUND_OVER }

	final Kind kind;
	final long round;
	/** Shown large, and the smaller line under it. Null when there is only a sound. */
	final String title, line;

	HuntNews(Kind kind, long round, String title, String line) {
		this.kind = kind;
		this.round = round;
		this.title = title;
		this.line = line;
	}

	/** The same news for the chatbox, or null for the last two seconds of a countdown. */
	String chat() {
		switch (kind) {
			case COUNTDOWN_TICK: return "3".equals(title) ? "3 seconds left. " + line + "." : null;
			case ROUND_START: return "The round has started. " + line + ".";
			case WRONG_GUESS: return "Wrong guess, that wasn't a hider.";
			case LAST_HIDER: return title + " " + line + ". Only the last hider remains.";
			default: return title + " " + line + ".";
		}
	}

	static HuntNews wrongGuess(HuntRound round) { return new HuntNews(Kind.WRONG_GUESS, round.round.id, null, null); }

	/** What is new between two reads of the same round, or null. Only what the website already tells this player. */
	static HuntNews between(HuntRound before, HuntRound now) {
		if (before == null || now == null || before.round.id != now.round.id) return null;
		long id = now.round.id;
		int left = 0;
		List<String> caught = new ArrayList<>();
		boolean me = false;
		for (HuntRound.Player player : now.players) {
			if (!"hider".equals(player.role)) continue;
			if (!player.found) {
				left++;
				continue;
			}
			if (before.players.stream().noneMatch(old -> old.id == player.id && !old.found && "hider".equals(old.role))) continue;
			if (now.me != null && now.me.id == player.id) me = true;
			else caught.add(Ui.plainText(player.name));
		}
		if (now.finished() && !before.finished()) return new HuntNews(Kind.ROUND_OVER, id, "Round over!",
			left == 0 ? "Everyone was found" : left == 1 ? "1 hider was never found" : left + " hiders were never found");
		String remaining = left == 0 ? "Nobody left to find" : left == 1 ? "1 hider left" : left + " hiders left";
		if (me) return new HuntNews(Kind.YOU_WERE_FOUND, id, "You were found!", remaining);
		if (!caught.isEmpty()) return new HuntNews(left == 1 ? Kind.LAST_HIDER : Kind.FOUND, id, "Found!",
			(caught.size() <= 2 ? String.join(" and ", caught) : caught.size() + " hiders") + ", " + remaining.toLowerCase(java.util.Locale.ROOT));
		if (now.seeking() && before.hiding()) return new HuntNews(Kind.ROUND_START, id, "Go!", now.hider() ? "The seekers are coming" : "Find them all");
		return null;
	}
}
