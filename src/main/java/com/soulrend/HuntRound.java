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
	}

	/** World map corners, both included. */
	static final class Area {
		int min_x, min_y, max_x, max_y;

		boolean contains(WorldPoint point) {
			return point.getX() >= min_x && point.getX() <= max_x && point.getY() >= min_y && point.getY() <= max_y;
		}
	}

	static final class Me {
		long id;
		String role;
		boolean can_seek;
		private JsonElement state;
		int wrong_guesses;
		Integer guesses_left;

		/** What this player chose, or null. */
		JsonObject state() { return object(state); }
	}

	static final class Player {
		long id;
		String name, role, claim;
		boolean found, can_claim;
		private JsonElement state;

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

	/** The hider with this name that this player can still find, or null. */
	Player target(String name) {
		if (!mayFind()) return null;
		for (Player player : players) if (player.can_claim && Rsn.same(player.name, name)) return player;
		return null;
	}

	/** Seconds until hiding or seeking ends, or -1 when no clock runs. */
	long secondsLeft(long now) {
		Long end = hiding() ? round.hiding_ends_epoch : seeking() ? round.seeking_ends_epoch : null;
		return end == null ? -1 : Math.max(0, end - server_time_epoch - (now - receivedAt) / 1000);
	}

	/** Why this player is not where the round is played, or "". Checked here; the position is never sent. */
	String placeWarning(int world, WorldPoint position) {
		if (me == null || finished()) return "";
		if (round.world != null && round.world != world) return "Go to world " + round.world;
		if (round.area != null && position != null && !round.area.contains(position))
			return round.area_name == null || round.area_name.isEmpty() ? "You are outside the area"
				: "Go back to " + round.area_name;
		return "";
	}
}
