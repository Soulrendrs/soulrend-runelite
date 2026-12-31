package com.soulrend;

import com.soulrend.BingoApiClient.Cheer;
import com.soulrend.BingoApiClient.Screen;
import com.soulrend.BingoApiClient.ScreenBoard;
import com.soulrend.BingoApiClient.ScreenCell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import javax.swing.Icon;

/** The team boards as last read from the website, ready to draw. Written by the poll, read by every frame. */
final class TeamScreen {
	static final int MAX_SIDE = 8;

	/** One place on a board. Immutable, apart from the picture that arrives later. */
	static final class Cell {
		final ScreenCell tile;
		/** When it was finished before our eyes, or 0. */
		final long doneAt;
		volatile Icon icon;
		boolean iconAsked;

		Cell(ScreenCell tile, long doneAt) {
			this.tile = tile;
			this.doneAt = doneAt;
		}
	}

	static final class Board {
		final int event, rows, columns, stage;
		final String name;
		/** By place; null is a tile the team can't see yet. */
		final Cell[] cells;
		final Set<List<Integer>> lines;
		/** When each place last became part of a finished line before our eyes, or 0. */
		final long[] lineAt;

		private Board(int event, String name, ScreenBoard next, Board last, long now) {
			// Going from the main board to the secret tiles, or back, is a fresh start: nothing there was finished just now.
			var before = last != null && last.stage == next.stage ? last : null;
			this.event = event;
			this.name = name;
			rows = next.rows;
			columns = next.columns;
			stage = next.stage;
			cells = new Cell[rows * columns];
			lineAt = new long[cells.length];
			boolean same = before != null && before.cells.length == cells.length;
			for (var tile : next.cells) {
				if (tile == null || tile.name == null || tile.place < 0 || tile.place >= cells.length) continue;
				Cell old = same ? before.cells[tile.place] : null;
				boolean known = old != null && old.tile.id == tile.id;
				var cell = new Cell(tile, !tile.done ? 0 : known && old.tile.done ? old.doneAt : before == null ? 0 : now);
				if (known) {
					cell.icon = old.icon;
					cell.iconAsked = old.iconAsked && old.icon != null;
				}
				cells[tile.place] = cell;
			}
			lines = new HashSet<>();
			if (same) System.arraycopy(before.lineAt, 0, lineAt, 0, lineAt.length);
			if (next.lines != null) for (var line : next.lines) {
				if (line == null || line.stream().anyMatch(place -> place == null || place < 0 || place >= cells.length)) continue;
				lines.add(line);
				if (same && !before.lines.contains(line)) for (int place : line) lineAt[place] = now;
			}
		}

		/** The open tile that is furthest along, or null when nothing has begun. */
		ScreenCell closest() {
			ScreenCell best = null;
			for (var cell : cells) {
				if (cell == null || cell.tile.done || progress(cell.tile) <= 0) continue;
				if (best == null || progress(cell.tile) > progress(best)) best = cell.tile;
			}
			return best;
		}
	}

	static double progress(ScreenCell tile) {
		return tile.done ? 1 : tile.value == null || tile.target == null || tile.target <= 0 ? 0
			: Math.max(0, Math.min(1, tile.value / (double) tile.target));
	}

	private final Map<Integer, Board> boards = new TreeMap<>();
	private final Map<Integer, Map<Integer, String>> neededByEvent = new TreeMap<>();
	private final Set<Integer> cheering = new HashSet<>();
	/** Cheers already shown. Kept across logouts, because the website repeats one for ten minutes. */
	private final Set<String> seenCheers = new HashSet<>();

	private volatile Board shown;
	private volatile Map<Integer, String> needed = Map.of();

	/** The board to draw: the one of the oldest bingo the player is in. */
	Board board() { return shown; }

	/** Item id to the tile it is for. */
	Map<Integer, String> needed() { return needed; }

	synchronized Board board(int event) { return boards.get(event); }

	synchronized boolean canCheer(int event) { return cheering.contains(event); }

	/** Takes one answer in and returns the names behind cheers that are new. */
	synchronized List<String> update(int event, String name, Screen screen, long now) {
		if (screen == null) {
			remove(event);
			return List.of();
		}
		var next = screen.board;
		if (next == null || next.cells == null || next.rows < 1 || next.rows > MAX_SIDE
			|| next.columns < 1 || next.columns > MAX_SIDE) boards.remove(event);
		else boards.put(event, new Board(event, name, next, boards.get(event), now));
		var items = new HashMap<Integer, String>();
		if (screen.needed != null) for (var item : screen.needed)
			if (item != null && item.id > 0 && item.tile != null) items.put(item.id, item.tile);
		neededByEvent.put(event, items);
		if (screen.can_cheer) cheering.add(event);
		else cheering.remove(event);
		publish();
		var from = new ArrayList<String>();
		if (screen.cheers != null) for (Cheer cheer : screen.cheers)
			if (cheer != null && cheer.id != null && cheer.from != null && !cheer.from.isBlank()
				&& cheer.from.length() <= 12 && seenCheers.add(cheer.id)) from.add(cheer.from);
		return from;
	}

	synchronized void remove(int event) {
		boards.remove(event);
		neededByEvent.remove(event);
		cheering.remove(event);
		publish();
	}

	synchronized void clear() {
		boards.clear();
		neededByEvent.clear();
		cheering.clear();
		publish();
	}

	private void publish() {
		shown = boards.isEmpty() ? null : boards.values().iterator().next();
		var all = new HashMap<Integer, String>();
		neededByEvent.values().forEach(items -> items.forEach(all::putIfAbsent));
		needed = Collections.unmodifiableMap(all);
	}
}
