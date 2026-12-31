package com.soulrend;

import com.soulrend.BingoApiClient.ConfirmedTile;
import com.soulrend.BingoApiClient.UnlockedTile;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.StringJoiner;
import java.util.stream.Collectors;

/**
 * What happened while this character was away: tiles teammates finished and missions that started. What was last seen
 * is kept in the plugin's own settings as "event:team:1,2,m,m9", one part per running bingo: finished tiles, then the
 * missions after an "m". The bare "m" tells that missions were kept at all, which older versions didn't.
 */
final class WelcomeBack {
	/** Followed by the character name. */
	static final String KEY = "seenTiles_";
	private static final String MISSION = "m";

	private WelcomeBack() {}

	static String key(String character) {
		return KEY + character.replace(':', '_').replace(' ', '_').toLowerCase(Locale.ROOT);
	}

	/** Tiles teammates finished since the last visit; empty when this board was never seen before. */
	static List<ConfirmedTile> news(String saved, int event, long team, List<ConfirmedTile> finished) {
		var seen = seen(saved, event, team);
		var news = new ArrayList<ConfirmedTile>();
		if (seen != null && finished != null) for (var tile : finished)
			if (tile != null && !tile.self && tile.name != null && !seen.contains(String.valueOf(tile.id))) news.add(tile);
		return news;
	}

	/** Missions that started since the last visit and can still be done. */
	static List<UnlockedTile> missions(String saved, int event, long team, List<UnlockedTile> open, List<ConfirmedTile> finished) {
		var seen = seen(saved, event, team);
		var news = new ArrayList<UnlockedTile>();
		if (seen == null || !seen.contains(MISSION) || open == null) return news;
		for (var tile : open) {
			if (!isMission(tile) || tile.name == null || seen.contains(MISSION + tile.id)) continue;
			boolean over = tile.timing != null && (tile.timing.expired || tile.timing.submission_closed);
			boolean done = finished != null && finished.stream().anyMatch(other -> other != null && other.id == tile.id);
			if (!over && !done) news.add(tile);
		}
		return news;
	}

	private static boolean isMission(UnlockedTile tile) {
		return tile != null && tile.stage == UnlockedTile.MISSION;
	}

	private static Set<String> seen(String saved, int event, long team) {
		if (saved != null) for (String part : saved.split(";"))
			if (part.startsWith(event + ":" + team + ":")) return new HashSet<>(List.of(part.substring(part.lastIndexOf(':') + 1).split(",")));
		return null;
	}

	/** The new value to keep: this board replaced, and bingos that are no longer running left out. */
	static String remember(String saved, Collection<Integer> running, int event, long team, Collection<Integer> finished, List<UnlockedTile> open) {
		var parts = new StringJoiner(";");
		if (saved != null) for (String part : saved.split(";")) {
			int colon = part.indexOf(':');
			if (colon > 0 && !part.startsWith(event + ":")
				&& running.stream().anyMatch(id -> part.startsWith(id + ":"))) parts.add(part);
		}
		var ids = new StringJoiner(",");
		finished.stream().sorted().forEach(id -> ids.add(String.valueOf(id)));
		if (open != null) {
			ids.add(MISSION);
			open.stream().filter(WelcomeBack::isMission).map(tile -> tile.id).sorted().forEach(id -> ids.add(MISSION + id));
		}
		return parts.add(event + ":" + team + ":" + ids).toString();
	}

	/** Finished tiles first, new missions as a badge; a card about missions only when nothing was finished. */
	static BingoBannerQueue.Card card(int event, String team, List<ConfirmedTile> news, List<UnlockedTile> missions, TeamScreen.Board board, Runnable onShown) {
		var pictures = news.isEmpty()
			? missions.stream().map(tile -> new BingoBannerQueue.Picture(tile.item_id, tile.icon_path, tile.skill)).collect(Collectors.toList())
			: news.stream().map(tile -> new BingoBannerQueue.Picture(tile.item_id, tile.icon_path, tile.skill)).collect(Collectors.toList());
		String started = missions.isEmpty() ? null : missions.size() == 1 ? "1 new mission" : missions.size() + " new missions";
		String finished = news.isEmpty() ? null : "Your team finished " + (news.size() == 1 ? news.get(0).name : news.size() + " tiles");
		var first = pictures.get(0);
		var card = new BingoBannerQueue.Card(event + ":welcome", finished == null ? started : finished, team, "", false, onShown,
			first.itemId, first.iconPath, first.skill);
		card.heading = "Welcome back!";
		if (pictures.size() > 1) card.pictures = pictures;
		if (finished != null && started != null) card.badges = List.of(new BingoBannerQueue.Badge(BingoBannerQueue.Badge.Kind.MISSION, started));
		// The chat has room for the names.
		var chat = new StringJoiner(" ").add(card.heading);
		if (finished != null) chat.add(finished + (news.size() == 1 ? "" : ": " + news.stream().map(tile -> tile.name).collect(Collectors.joining(", "))) + ".");
		if (started != null) chat.add(started + ": " + missions.stream().map(tile -> tile.name).collect(Collectors.joining(", ")) + ".");
		var closest = board == null ? null : board.closest();
		if (closest != null) chat.add("Closest: " + closest.name + String.format(Locale.ROOT, ", %,d / %,d%s", closest.value, closest.target,
			BingoApiClient.unitSuffix(closest.unit)) + ".");
		card.chat = chat.toString();
		return card;
	}
}
