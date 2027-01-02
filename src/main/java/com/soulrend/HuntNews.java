package com.soulrend;

import com.soulrend.overhaul.EventType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Something that just happened in a round, for every game that is played in rounds. */
final class HuntNews {
	/** A countdown and the start of seeking stand on screen as large words. The others are popups. */
	enum Kind {
		COUNTDOWN_TICK, HIDING_START, ROUND_START, NEW_ROUND, FOUND, YOU_WERE_FOUND, WRONG_GUESS, LAST_HIDER, HINT, ROUND_OVER,
		/** A find that staff check first, and one they did not accept. */
		FIND_WAITS("HINT"), FIND_REFUSED("WRONG_GUESS"),
		/** A hider who stayed away too long, and a picture of a hiding spot. */
		HIDER_LEFT("HINT"), PICTURE("HINT"),
		/** The results are out. */
		EVENT_OVER("BINGO_END");

		/** The sound of the same name, or that of a moment that feels the same. */
		final BannerSoundService.BingoCue cue;

		Kind() { cue = BannerSoundService.BingoCue.valueOf(name()); }
		Kind(String sound) { cue = BannerSoundService.BingoCue.valueOf(sound); }
	}

	final Kind kind;
	final long round;
	/** What happened, and the rest of the sentence. */
	final String title, line;
	/** The large line of the popup and the small one under it, or null when there is no popup. */
	private String about, detail;
	private final List<BingoBannerQueue.Badge> badges = new ArrayList<>();

	HuntNews(Kind kind, long round, String title, String line) {
		this.kind = kind;
		this.round = round;
		this.title = title;
		this.line = line;
	}

	private HuntNews popup(String about, String detail) {
		this.about = about;
		this.detail = detail;
		return this;
	}

	private void badge(BingoBannerQueue.Badge.Kind kind, String text) { badges.add(new BingoBannerQueue.Badge(kind, text)); }

	/** Large words for the clock: they have to be read without looking away from the game. */
	boolean words() { return kind == Kind.COUNTDOWN_TICK || kind == Kind.ROUND_START; }

	/** The same news for the chatbox, or null for the last two seconds of a countdown. */
	String chat() {
		switch (kind) {
			case COUNTDOWN_TICK: return "3".equals(title) ? "3 seconds left. " + line + "." : null;
			case ROUND_START: return ("Go!".equals(title) ? "The round has started." : title) + " " + line + ".";
			case LAST_HIDER: return title + " " + line.replace("1 hider left", "only 1 hider left") + ".";
			default: return line.isEmpty() ? title : title + " " + line + (line.endsWith(".") || line.endsWith("!") || line.endsWith("?") ? "" : ".");
		}
	}

	/** One popup for all rounds: newer news takes the place of older news. */
	static final String CARD = "hunt:round";

	/** The popup of this news, or null when it has none. The sound and the chat line come at once, so not with the popup. */
	BingoBannerQueue.Card card(EventType type) {
		if (about == null) return null;
		var card = new BingoBannerQueue.Card(CARD, about, null, detail, false, () -> { }, 0, null, null);
		card.about = type;
		card.heading = title;
		card.badges = List.copyOf(badges);
		return card;
	}

	static HuntNews wrongGuess(HuntRound round, int left) {
		return new HuntNews(Kind.WRONG_GUESS, round.round.id, "Wrong guess, that wasn't a hider.",
			left < 0 ? "" : left == 0 ? "You are out of guesses." : left == 1 ? "1 guess left." : left + " guesses left.");
	}

	/** What a seeker does while the others hide. Advice only: nothing checks it. */
	static final String WAIT = "Don't walk around: go to your house (POH) and wait there.";

	/** This player's role, told once: when the hiding starts, or later for who comes in later. */
	static HuntNews newRound(HuntRound round, String tip, long now) {
		if (round.hiding() && !round.hider()) tip = WAIT;
		var news = new HuntNews(round.hiding() ? Kind.HIDING_START : Kind.NEW_ROUND, round.round.id, "Round " + round.round.number + "!",
			round.hider() ? "You hide this time" : "You seek this time");
		news.popup(round.hider() ? "You hide" : "You seek", tip);
		if (!round.where().isEmpty()) news.badge(BingoBannerQueue.Badge.Kind.MISSION, round.where());
		long left = round.secondsLeft(now);
		if (left > 0) news.badge(BingoBannerQueue.Badge.Kind.TIME, HuntPanel.clock(left) + (!round.hiding() ? round.hider() ? " to stay hidden" : " to seek" : round.hider() ? " to hide" : " until you seek"));
		return news;
	}

	/** What the seeker of this many finds gets on top, such as "5 extra guesses", or "". */
	private static String extraGuesses(HuntRound round, long finds) {
		long extra = round.me == null || round.me.guesses_left == null ? 0 : finds * round.round.find_bonus_guesses;
		return extra <= 0 ? "" : extra == 1 ? "1 extra guess" : extra + " extra guesses";
	}

	private static String left(int hiders) {
		return hiders == 0 ? "Nobody left to find" : hiders == 1 ? "1 hider left" : hiders + " hiders left";
	}

	/** What is new between two reads of the same round, oldest first. Only what the website already tells this player. */
	static List<HuntNews> between(HuntRound before, HuntRound now) {
		var news = new ArrayList<HuntNews>();
		if (before == null || now == null || before.round.id != now.round.id) return news;
		long id = now.round.id;
		if (now.seeking() && before.hiding()) news.add(started(now));
		int left = 0;
		var caught = new ArrayList<HuntRound.Player>();
		HuntRound.Player me = null;
		for (HuntRound.Player player : now.players) {
			if (!"hider".equals(player.role)) continue;
			if (!player.found) {
				if (!player.left) left++;
				continue;
			}
			if (before.players.stream().noneMatch(old -> old.id == player.id && !old.found && "hider".equals(old.role))) continue;
			if (now.me != null && now.me.id == player.id) me = player;
			else caught.add(player);
		}
		if (now.finished()) {
			if (!before.finished()) news.add(over(now, left));
			if (now.round.event_over && !before.round.event_over) news.add(eventOver(now));
			return news;
		}
		String remaining = left(left);
		if (me != null) {
			var found = new HuntNews(Kind.YOU_WERE_FOUND, id, "You were found!", remaining);
			found.popup(me.finder().isEmpty() ? remaining : me.finder(), me.finder().isEmpty() ? "" : "found you");
			if (!me.finder().isEmpty()) found.badge(BingoBannerQueue.Badge.Kind.MISSION, remaining);
			news.add(found);
		} else if (!caught.isEmpty()) {
			var names = new ArrayList<String>();
			for (var player : caught) names.add(Ui.plainText(player.name));
			String who = caught.size() <= 2 ? String.join(" and ", names) : caught.size() + " hiders";
			String extra = extraGuesses(now, caught.stream().filter(player -> "confirmed".equals(player.claim)).count());
			var found = new HuntNews(left == 1 ? Kind.LAST_HIDER : Kind.FOUND, id, "Found!", who + ", " + remaining.toLowerCase(Locale.ROOT)
				+ (extra.isEmpty() ? "" : ". You get " + extra));
			String finder = caught.size() > 1 ? "" : "confirmed".equals(caught.get(0).claim) ? "you" : caught.get(0).finder();
			found.popup(who, finder.isEmpty() ? "" : "by " + finder);
			found.badge(BingoBannerQueue.Badge.Kind.MISSION, left == 1 ? "Only 1 hider left" : remaining);
			if (!extra.isEmpty()) found.badge(BingoBannerQueue.Badge.Kind.POINTS, "+" + extra);
			news.add(found);
		}
		for (HuntRound.Player player : now.players) {
			String claim = player.claim == null ? "" : player.claim, name = Ui.plainText(player.name);
			if (claim.isEmpty() || before.players.stream().anyMatch(old -> old.id == player.id && claim.equals(old.claim))) continue;
			if ("pending".equals(claim)) news.add(new HuntNews(Kind.FIND_WAITS, id, "Find sent!", name + ", staff check it first")
				.popup(name, "Staff check it first"));
			else if ("rejected".equals(claim)) news.add(new HuntNews(Kind.FIND_REFUSED, id, "Find not accepted.", "Staff did not count " + name)
				.popup(name, "Staff did not count this one"));
		}
		for (HuntRound.Player player : now.players) {
			HuntRound.Player old = before.players.stream().filter(row -> row.id == player.id).findFirst().orElse(null);
			String name = Ui.plainText(player.name);
			if (player.left && old != null && !old.left && !player.found)
				news.add(new HuntNews(Kind.HIDER_LEFT, id, name + " is gone and no longer counts.", remaining).popup(name, "Gone for too long, no longer counts"));
			if (player.picture != null && (old == null || old.picture == null))
				news.add(new HuntNews(Kind.PICTURE, id, "New picture!", "See part of " + name + "'s spot in the side panel")
					.popup("Picture of " + name + "'s spot", "In the side panel. It zooms out over time"));
		}
		// Hiders know where they are; hints are for who looks.
		if (now.me != null && now.me.can_seek && now.hints.size() > before.hints.size()) {
			var hint = now.hints.get(now.hints.size() - 1);
			String about = hint.about == null ? "" : Ui.plainText(hint.about), text = Ui.plainText(hint.text);
			news.add(new HuntNews(Kind.HINT, id, about.isEmpty() ? "New hint!" : "New hint about " + about + "!", text).popup(text, ""));
		}
		return news;
	}

	static HuntNews started(HuntRound round) {
		// "Go!" is for who may walk now. Hiders stay where they are.
		return round.hider() ? new HuntNews(Kind.ROUND_START, round.round.id, "Stay put!", "The seekers are coming")
			: new HuntNews(Kind.ROUND_START, round.round.id, "Go!", "Find them all");
	}

	private static HuntNews eventOver(HuntRound round) {
		boolean played = !round.standing().isEmpty(), won = played && round.me.event_place == 1;
		String place = won ? "You won" : "You finished #" + (played ? round.me.event_place : ""), points = !played ? "" : round.me.event_points == 1 ? "1 point" : round.me.event_points + " points";
		var news = new HuntNews(Kind.EVENT_OVER, round.round.id, "The event is over!", played ? place + " with " + points : "See the results on the event page")
			.popup(played ? place : "Thanks for playing", "See the results on the event page");
		if (played) news.badge(BingoBannerQueue.Badge.Kind.POINTS, points);
		return news;
	}

	private static HuntNews over(HuntRound round, int left) {
		String line = left == 0 ? "Everyone was found" : left == 1 ? "1 hider was never found" : left + " hiders were never found";
		var news = new HuntNews(Kind.ROUND_OVER, round.round.id, "Round over!",
			(round.round.no_guesses ? "All guesses are used. " : "") + line)
			.popup(round.round.no_guesses ? "All guesses are used" : line, round.round.no_guesses ? line : "");
		if (!round.standing().isEmpty()) news.badge(BingoBannerQueue.Badge.Kind.MISSION, "#" + round.me.event_place + " in the event");
		if (round.me != null && round.me.points != null && round.me.points > 0) {
			news.badge(BingoBannerQueue.Badge.Kind.POINTS, round.me.points == 1 ? "1 point" : round.me.points + " points");
			if (round.me.place != null && round.me.place == 1)
				news.badge(BingoBannerQueue.Badge.Kind.FIRST_TEAM, "Best of this round");
		}
		return news;
	}
}
