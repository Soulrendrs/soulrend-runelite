package com.soulrend;

import java.util.*;

public class PluginConfigResponse {
	/** When this config was asked for (client clock): what it says about completions is as of then. Not on the wire. */
	transient long asOf;
	/**
	 * The site's capability list. The plugin never gates on site versions (the site deploys first);
	 * the only one read is {@code push-ws}, a runtime switch. Contract: docs/PLUGIN_WIRE.md in the site repo.
	 */
	ServerInfo server;

	static class ServerInfo {
		List<String> capabilities;
	}

	boolean serverSupports(String capability) {
		return server != null && server.capabilities != null && server.capabilities.contains(capability);
	}


	EventInfo event;
	TeamInfo team;
	PlayerInfo player;
	/**
	 * Server-resolved board summary keyed to the token's USER (linked member → live enrollment) —
	 * lets the sidebar show the home board at the login screen, before an in-game account resolves.
	 * Null when the user isn't enrolled in a live event (or on older sites).
	 */
	HomeBoard homeBoard;

	static class HomeBoard extends BoardTally {
		/** Event identity for the local board projection. */
		int eventId;
		String eventName;
	}

	/** Every live board this character is on, the addressed one first: the plugin tracks them all. */
	List<HomeBoard> boards;

	/** Is any board live? Its tiles ride the tracked lists and the rule table, tagged by board. */
	boolean live() {
		return boards != null && !boards.isEmpty();
	}

	/** Is this board one of them? */
	boolean live(int eventId) {
		return boards != null && boards.stream().anyMatch(b -> b.eventId == eventId);
	}

	/**
	 * THE WHOLE BOARD'S FRACTION, from the server — not from what this plugin can see.
	 *
	 * <p>The tracked lists carry only tiles the plugin can DETECT: a drop, a KC, an XP goal. A manual
	 * tile never arrives, so counting the rows in hand denominated a 25-tile board at 10 and reported
	 * "5 / 10 tiles · 50%" beside a website, a Discord post and this same plugin's clan-switcher row
	 * all saying 5 / 25. Null on a site that predates the field, where the local count is all there is.</p>
	 */
	BoardTally board;

	/** Earned/total for the board as a whole — points on a points board, tiles otherwise. */
	static class BoardTally {
		int tilesComplete, tilesTotal;
	}

	// Set on a no-active-event response when the logged-in RSN IS a player in a live bingo but this
	// account isn't linked to it — the plugin warns so tracking isn't silently off. Null otherwise.
	String unlinkedActiveEvent;

	/**
	 * Whose the logged-in character is: {@code yours} | {@code other} (claimed by another Soulrend
	 * account — nothing tracks for this token) | {@code ignored} (marked Not my account) |
	 * {@code unclaimed}. {@code null} at the login screen and on older sites.
	 */
	String accountStanding;
	/** Every tracked tile's count, for the panel's live counts and a combo's part lines. */
	List<TileCount> tiles;
	// Site stat keys ("cluesElite", "collectionsLogged") for the hiscores counters that are neither a
	// boss nor a skill. Pushed by KEY rather than in-game name — the plugin reads each from a named
	// varbit, so there's nothing to map — and only for the ones the client can actually answer
	// (see ActivityStats).
	List<String> trackedActivityKeys;
	List<CompletedTile> completedTiles;   // team-level tile completions (all tile types)
	List<TrackedCombo> trackedCombos;     // combo tiles: their parts ride the lists above (partOf)

	// Merged read-bootstrap (GET /api/plugin/config now returns these so login is one call):
	Me me;
	List<String> alwaysNotifyItems;             // server-managed always-post item names (prestige drops)
	List<Integer> alwaysNotifyItemIds;          // ^ resolved to item ids server-side, for reliable id-match
	boolean showKillCount = true;               // server toggle: include boss/raid KC on rare-drop posts
	// Clan-wide rare-drop rarity floor (1-in-N). A member may post only drops at least this rare;
	// their own setting can be stricter but not looser. 0 / absent = no clan floor. Lets an admin
	// quiet a noisy channel for everyone from the site instead of asking each member to edit config.
	// What the SERVER knows about a drop and the client cannot:
	// which monster a pet actually comes from, and which items a source hands over every kill.
	// Null against an older site, and every read of it degrades to the old guess-from-context
	// behaviour rather than to nothing.
	DropFacts dropFacts;

	/**
	 * Items that count toward luck on this site: reported as moments
	 * whatever they sell for, so an untradeable unique reaches the event's luck boards and not only
	 * its first collection-log unlock. Null on older sites.
	 */
	List<Integer> luckItemIds;
	/** Which level-ups the clan and the player's own webhooks want; null on older sites. */
	LevelRules.Sets levelRules;
	/**
	 * On a game-mode world, that mode's own thresholds: the loosest of the player's clans', each clan
	 * re-checking its own on the site. 0 / null = the main-game gate. Null on the main game.
	 */
	ModeThresholds modeThresholds;
	/** A game-mode world none of the live boards count: no tile tracking, no tile popups. */
	boolean quiet;

	static class ModeThresholds {
		LevelRules levelRules;
	}
	/**
	 * Server-supplied drop knowledge. Both maps are keyed by LOWERCASED name — the item's for
	 * {@code guaranteed}, the pet's for {@code pets} — because that is what the client has in hand
	 * when a post is being written, and it survives an item-id variant swap.
	 */
	static class DropFacts {
		/** Pet name -> where it really comes from. */
		Map<String, Pet> pets;

		static class Pet {
			/** Every source that drops this pet. Empty for a skilling pet — there is no monster. */
			List<String> sources;
			/** "npc" (killable, so a rate and a KC exist), "event" (raid/minigame), or "skill". */
			String kind;
			/** For a skilling pet, the skill it comes from. Null otherwise. */
			String skill;
		}
	}

	/** What this person's posts do, resolved by the site (lib/notifyPrefs): their /settings choices AND the clan's channels. */
	static class Me {
		boolean drops, pets, deaths, levels, levelsClan;
		/** Screenshot gates: the site judges the post itself. */
		long dropMin, keyMin;
		/** CombatAchievementTier names that post; quest difficulties that post ("*" = all). */
		List<String> ca = new ArrayList<>(), quests = new ArrayList<>();
		/** Screenshot privacy preferences for the legacy notification configuration. */
		Map<String, Boolean> hide;
		/** Game lines that post, as the site resolved them (NotifyFacts.glob). */
		List<Watch> watch = new ArrayList<>();
		/** Post kinds (or channels) whose announcement goes without a screenshot. Never tile proofs. */
		List<String> noShot = new ArrayList<>();
		/** Hook kinds that are on, with their floor: "ge" (gp), "ext". */
		Map<String, Long> on;
	}

	static class Watch {
		String k, g;
		long every, min;
		boolean shot;
	}


	static class EventInfo {
		int id;
		String name, startDate, endDate, forceEndedAt;
		// Drives which in-game Soulrend view opens for the player's own active event:
		//   format="tilerace" -> race track; format="bingo" + scoringMode="points" -> accordion;
		//   format="bingo" + scoringMode="tiles" -> square grid. May be null on older servers.
		String format;         // "tilerace" | "bingo" | "ladder" | null
		// Reveal-policy events (showdown / lucky draw / bounty / ladder rotation) only — null/0 on
		// classic events and older servers. The tracked* lists already contain ONLY revealed, still-open
		// tiles.
		String revealPolicy;   // "scheduled" | "interval" | "bounty" | "rotating" | null
		// Open missions on a reveal-mode board (revealed + still-open), for the in-game "New mission!"
		// banner. Absent on classic boards.
		List<Mission> missions;
		// Lock-out (bounty / lockout) events: the most recent EVENT-WIDE claims, so the plugin can
		// announce "X claimed <mission>" to other players. Absent on non-lockout events.
		List<Claim> recentClaims;
	}

	static class Mission {
		int tileId;
		String label;
		// points: face value before the decay ramp
		int points;
		String category;
	}

	static class Claim {
		int tileId;
		String label;
		int points;
		// rsn: finisher's RSN, null when unattributed; at: ISO completion time
		String rsn, at;
	}

	static class TeamInfo {
		int id;
		String name, color;
	}

	static class PlayerInfo {
		int id;
	}


	/** What every tile on the wire shares (tracked tiles and the board's). */
	abstract static class TrackedTile {
		// position: board position — the list mirrors the site's tile order (0 on old servers)
		int tileId, position;
		// description: tile description, for the clog task accordion
		String label, description;
		int points;           // Leagues-style reward value (0 = not a points event)
		String category;      // free-text grouping (boss/skill) for the clog task filter
		// A COMBO's part (trackedCombos): credited exactly like any tile of its kind, but not a board
		// tile of its own — it folds under its combo, which is what pins and scores. Absent elsewhere.
		Integer partOf;
		/** Another board's tile (its eventId); null on the addressed board. */
		HomeBoard board;
	}

	static class CompletedTile {
		int tileId;
		String label;
		int points;   // tile difficulty/reward value — used to pick the "hardest" to banner
		String completedBy; // crediting player of the finishing submission; null for stat/manual tiles
		Integer partOf; // a combo's part finishing: progress on the combo, not a tile complete
		HomeBoard board; // as TrackedTile.board
	}

	/**
	 * A COMBO tile: done when its parts satisfy the rule ("any" one, "all", or at least {@code needed}
	 * of them — "nOf"). The parts ride the ordinary tracked lists tagged {@code partOf}; this says how
	 * they fold together. The site counts {@code done} and decides completion.
	 */
	static class TrackedCombo extends TrackedTile {
		String rule;
		// percent: rule "mix" only, weighted progress 0–100, done at 100
		int needed, done, percent;
		List<ComboPart> parts;
		boolean completed;
	}

	static class ComboPart {
		int tileId;
		String label;
		boolean completed;
	}

	static class TileCount {
		int t;
		long have, of;
		boolean set; // a set / collection tile: counts pieces, not what the panel shows
	}
}
