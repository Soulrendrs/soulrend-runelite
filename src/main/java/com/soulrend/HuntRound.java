package com.soulrend;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.soulrend.overhaul.EventKey;
import com.soulrend.overhaul.EventType;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import net.runelite.api.coords.WorldPoint;

/** One round as the website describes it to this player. Read only; the server decides all of it. */
final class HuntRound {
	static final int MAX_PLAYERS = 100;

	static final class Event {
		String key, type, name;
	}

	static final class Details {
		long id;
		int number;
		String phase;
		Integer world;
		String area_name;
		Area area;
		Long hiding_ends_epoch, seeking_ends_epoch;
		/** The round ended because no seeker had a guess left. False on an older website. */
		boolean no_guesses;
		/** The results are out and this was the last round. False on an older website. */
		boolean event_over;
		/** Where the next round is played, known during the break. Null on an older website. */
		String next_area_name;
		Area next_area;
		/** When the next round starts by itself. Null while one is played, when staff start it, or on an older website. */
		Long next_round_epoch;
		/** Extra guesses for the seeker with every find in this round, or 0. */
		int find_bonus_guesses;
	}

	/** World map corners, both included. */
	static final class Area {
		int min_x, min_y, max_x, max_y;
		/** The overlapping boxes of a shape that is no rectangle; the corners above are then around all of them. Or null. */
		List<Area> parts;

		List<Area> boxes() { return parts == null || parts.isEmpty() ? List.of(this) : parts; }

		boolean contains(WorldPoint point) {
			return inside(point.getX(), point.getY()) >= 0;
		}

		/** How many tiles this tile is from the edge: 0 on the last tile inside, negative outside. */
		int inside(int x, int y) {
			int best = Integer.MIN_VALUE;
			for (Area box : boxes())
				best = Math.max(best, Math.min(Math.min(x - box.min_x, box.max_x - x), Math.min(y - box.min_y, box.max_y - y)));
			return best;
		}
	}

	static final class Me {
		long id;
		String role;
		boolean can_seek;
		private JsonElement state;
		int wrong_guesses;
		Integer guesses_left;
		/** What this round is worth to this player, and their place in it. Null on an older website. */
		Integer points, place;
		/** All rounds together, once this one is over. Null before that and on an older website. */
		Integer event_points, event_place;
		/** This hider said they are in their spot. Null on an older website, which doesn't know the button. */
		Boolean ready;
		/** Whether hiders can show seekers a picture of their spot in this game, and whether this one does. */
		boolean may_show_spot, shows_spot;

		/** What this player chose, or null. */
		JsonObject state() { return object(state); }
	}

	static final class Player {
		long id;
		String name, role, claim;
		boolean found, can_claim;
		/** Who found this hider. Null on an older website. */
		List<String> found_by;
		/** "here", "away" from the place of the round, "online" or "offline" for a hider, or "" when nobody knows. */
		String online;
		/** This hider was gone for too long and doesn't have to be found any more. */
		boolean left;
		/** The step of the picture of this hider's spot that this player may see now, or null without one. */
		Integer picture;
		private JsonElement state;

		/** The first who found this hider, or "". */
		String finder() { return found_by == null || found_by.isEmpty() || found_by.get(0) == null ? "" : Ui.plainText(found_by.get(0)); }

		/** What the game lets this player know about the other one, or null. */
		JsonObject state() { return object(state); }
	}

	static final class Hint {
		String text, about;
	}

	private static JsonObject object(JsonElement state) {
		return state != null && state.isJsonObject() ? state.getAsJsonObject() : null;
	}

	String token;
	long server_time_epoch;
	Event event;
	Details round;
	Me me;
	List<Player> players;
	List<Hint> hints;
	/** When this answer arrived, so countdowns never depend on the computer's own date. */
	transient long receivedAt;

	/** An answer without a round has round == null; an incomplete one is refused. */
	static HuntRound parse(Gson gson, String body, long now) throws IOException {
		try {
			HuntRound view = gson.fromJson(body, HuntRound.class);
			if (view == null) throw new IOException("Empty round");
			view.receivedAt = now;
			if (view.round == null) return view;
			if (view.token == null || view.event == null || view.event.name == null || view.round.id <= 0
				|| view.round.phase == null || view.players == null || view.players.size() > MAX_PLAYERS
				|| view.hints == null || view.key() == null
				|| view.players.stream().anyMatch(player -> player == null || player.name == null || player.role == null)
				|| view.hints.stream().anyMatch(Objects::isNull)) throw new IOException("Incomplete round");
			return view;
		} catch (JsonParseException | IllegalArgumentException e) {
			throw new IOException("Invalid round", e);
		}
	}

	EventKey key() {
		int split = event.key == null ? -1 : event.key.lastIndexOf(':');
		if (split < 0 || EventType.of(event.type) == null) return null;
		return EventKey.fromWire(event.type, Long.parseLong(event.key.substring(split + 1)), event.key);
	}

	boolean setup() { return "setup".equals(round.phase); }
	boolean hiding() { return "hiding".equals(round.phase); }
	boolean seeking() { return "seeking".equals(round.phase); }
	boolean finished() { return "finished".equals(round.phase); }
	boolean hider() { return me != null && "hider".equals(me.role); }
	/** This player may report finds right now. */
	boolean mayFind() { return me != null && me.can_seek && seeking(); }

	/** This player's own row in the list, or null. */
	Player mine() {
		if (me != null) for (Player player : players) if (player.id == me.id) return player;
		return null;
	}

	/** This hider was found and has nothing left to do. */
	boolean out() {
		Player mine = mine();
		return hider() && mine != null && mine.found && !me.can_seek;
	}

	/** Hiders who still have to be found. */
	java.util.stream.Stream<Player> hidden() {
		return players.stream().filter(player -> "hider".equals(player.role) && !player.found && !player.left);
	}

	/** Every hider who is left is logged out, so there is nobody to find right now. */
	boolean nobodyOnline() { return hidden().findAny().isPresent() && hidden().allMatch(player -> "offline".equals(player.online)); }

	/** A find of this player waits until someone confirms it. */
	boolean waiting() { return players.stream().anyMatch(player -> "pending".equals(player.claim)); }

	/** Where it is played, such as "Varrock · World 330", or "". */
	String where() {
		String area = round.area_name == null ? "" : round.area_name;
		return area + (round.world == null ? "" : (area.isEmpty() ? "" : " · ") + "World " + round.world);
	}

	/** The hider with this name that this player can still find, or null. */
	Player target(String name) {
		if (!mayFind()) return null;
		for (Player player : players) if (player.can_claim && Rsn.same(player.name, name)) return player;
		return null;
	}

	/** The area to draw: this round's, or the next one's during the break. Null for no limit. */
	Area border() { return me == null ? null : finished() ? round.next_area : round.area; }

	/** Seconds until hiding or seeking ends, or -1 when no clock runs. */
	long secondsLeft(long now) {
		Long end = hiding() ? round.hiding_ends_epoch : seeking() ? round.seeking_ends_epoch : null;
		return end == null ? -1 : Math.max(0, end - server_time_epoch - (now - receivedAt) / 1000);
	}

	/** Seconds until the next round starts by itself, or -1 when that is not known. */
	long secondsToNext(long now) {
		return !finished() || round.next_round_epoch == null ? -1
			: Math.max(0, round.next_round_epoch - server_time_epoch - (now - receivedAt) / 1000);
	}

	/** Where this player stands in the whole event, or "". After one round that is the same as the round itself. */
	String standing() {
		return me == null || me.event_points == null || me.event_place == null || me.event_points <= 0 ? ""
			: "#" + me.event_place + " in the event with " + (me.event_points == 1 ? "1 point" : me.event_points + " points");
	}

	/** This hider can still say that they are in their spot. */
	boolean mayGetReady() { return hider() && hiding() && Boolean.FALSE.equals(me.ready); }

	/** Why this player is not where the round is played, or "". Checked here; the position is never sent. */
	String placeWarning(int world, WorldPoint position) {
		if (me == null || finished()) return "";
		if (round.world != null && round.world != world) return "Go to world " + round.world;
		// Before the seeking starts, only hiders have to be there: seekers wait in their house.
		if (round.area != null && position != null && (hider() || seeking()) && !round.area.contains(position))
			return round.area_name == null || round.area_name.isEmpty() ? "You are outside the area"
				: "Go to " + round.area_name;
		return "";
	}
}
