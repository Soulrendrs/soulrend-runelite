package com.soulrend;

import com.soulrend.BingoApiClient.ConfirmedTile;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.StringJoiner;
import java.util.stream.Collectors;

/**
 * What the team finished while this character was away. The finished tiles last seen are kept in the plugin's own
 * settings as "event:team:1,2,3", one part per running bingo.
 */
final class WelcomeBack {
	/** Followed by the character name. */
	static final String KEY = "seenTiles_";

	private WelcomeBack() {}

	static String key(String character) {
		return KEY + character.replace(':', '_').replace(' ', '_').toLowerCase(Locale.ROOT);
	}

	/** Tiles teammates finished since the last visit; empty when this board was never seen before. */
	static List<ConfirmedTile> news(String saved, int event, long team, List<ConfirmedTile> finished) {
		var seen = seen(saved, event, team);
		var news = new ArrayList<ConfirmedTile>();
		if (seen != null && finished != null) for (var tile : finished)
			if (tile != null && !tile.self && tile.name != null && !seen.contains(tile.id)) news.add(tile);
		return news;
	}

	private static Set<Integer> seen(String saved, int event, long team) {
		if (saved != null) for (String part : saved.split(";")) {
			if (!part.startsWith(event + ":" + team + ":")) continue;
			var ids = new HashSet<Integer>();
			for (String id : part.substring(part.lastIndexOf(':') + 1).split(",")) {
				try {
					ids.add(Integer.valueOf(id));
				} catch (NumberFormatException ignored) {
					// An empty list, or a damaged id: the tile then simply counts as new.
				}
			}
			return ids;
		}
		return null;
	}

	/** The new value to keep: this board replaced, and bingos that are no longer running left out. */
	static String remember(String saved, Collection<Integer> running, int event, long team, Collection<Integer> finished) {
		var parts = new StringJoiner(";");
		if (saved != null) for (String part : saved.split(";")) {
			int colon = part.indexOf(':');
			if (colon > 0 && !part.startsWith(event + ":")
				&& running.stream().anyMatch(id -> part.startsWith(id + ":"))) parts.add(part);
		}
		var ids = new StringJoiner(",");
		finished.stream().sorted().forEach(id -> ids.add(String.valueOf(id)));
		return parts.add(event + ":" + team + ":" + ids).toString();
	}

	static BingoBannerQueue.Card card(int event, String team, List<ConfirmedTile> news, TeamScreen.Board board, Runnable onShown) {
		var closest = board == null ? null : board.closest();
		var first = news.get(0);
		String names = news.size() == 1 ? "" : news.stream().map(tile -> tile.name).collect(Collectors.joining(", "));
		String next = closest == null ? null : "Closest: " + closest.name + String.format(Locale.ROOT, ", %,d / %,d%s", closest.value, closest.target,
				BingoApiClient.unitSuffix(closest.unit));
		var card = new BingoBannerQueue.Card(event + ":welcome", "Your team finished "
			+ (news.size() == 1 ? first.name : news.size() + " tiles"), team, "", false, onShown,
			first.item_id, first.icon_path, first.skill);
		card.heading = "Welcome back!";
		card.note = next;
		if (news.size() > 1) card.names = news.stream().map(tile -> tile.name).collect(Collectors.toList());
		if (news.size() > 1) card.pictures = news.stream()
			.map(tile -> new BingoBannerQueue.Picture(tile.item_id, tile.icon_path, tile.skill)).collect(Collectors.toList());
		card.chat = "Welcome back! " + card.objective + (names.isEmpty() ? "" : ": " + names) + "." + (next == null ? "" : " " + next + ".");
		return card;
	}
}
