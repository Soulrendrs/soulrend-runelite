package com.soulrend;

import com.soulrend.BingoApiClient.UnlockedTile;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.Locale;
import javax.swing.Icon;
import net.runelite.api.Client;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.tooltip.Tooltip;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;

/**
 * The team's board, small and movable. A finished tile lights up, a finished line flashes gold.
 * When the board is finished, the secret tiles take its place (purple edge) and then the final tile (gold edge).
 */
final class BoardOverlay extends Overlay {
	static final int GAP = 2, PAD = 4, MIN_CELL = 14, MAX_CELL = 56, DEFAULT_CELL = 26;
	static final long TILE_FLASH_MS = 4000, LINE_FLASH_MS = 5000;
	private static final Color BACK = new Color(0x18, 0x12, 0x1f, 215), EDGE = new Color(0x564462);
	private static final Color OPEN = new Color(0x34283e), HIDDEN = new Color(0x221a2b), DONE = new Color(0x6b5220);
	private static final Color GOLD = new Color(0xf0ca79), PURPLE = new Color(0xb59af4), FAINT = new Color(0x6d5a7e);

	private final Client client;
	private final SoulrendConfig config;
	private final TeamScreen screen;
	private final TileIcons icons;
	private final TooltipManager tooltips;

	BoardOverlay(Client client, SoulrendConfig config, TeamScreen screen, TileIcons icons, TooltipManager tooltips) {
		this.client = client;
		this.config = config;
		this.screen = screen;
		this.icons = icons;
		this.tooltips = tooltips;
		setPosition(OverlayPosition.TOP_LEFT);
		setMovable(true);
		setResizable(true);
		setMinimumSize(60);
	}

	@Override public String getName() { return "SoulrendBoard"; }

	@Override public Dimension render(Graphics2D g) {
		var board = screen.board();
		if (board == null || !config.boardOnScreen()) return null;
		int cell = cellSize(getPreferredSize(), board.columns);
		for (var tile : board.cells) {
			if (tile == null || tile.iconAsked) continue;
			tile.iconAsked = true;
			icons.load(tile.tile.item_id, tile.tile.skill, tile.tile.icon_path, icon -> tile.icon = icon);
		}
		paint(g, board, cell, System.currentTimeMillis(), PopupMood.animates(config));
		var mouse = client.getMouseCanvasPosition();
		var at = getBounds();
		if (mouse != null && at != null) {
			int place = placeAt(mouse.getX() - at.x, mouse.getY() - at.y, cell, board);
			if (place >= 0) tooltips.add(new Tooltip(stageLabel(board.stage) + describe(board.cells[place])));
		}
		return size(board, cell);
	}

	static int cellSize(Dimension preferred, int columns) {
		if (preferred == null) return DEFAULT_CELL;
		return Math.max(MIN_CELL, Math.min(MAX_CELL, (preferred.width - 2 * PAD + GAP) / columns - GAP));
	}

	static Dimension size(TeamScreen.Board board, int cell) {
		return new Dimension(2 * PAD - GAP + board.columns * (cell + GAP), 2 * PAD - GAP + board.rows * (cell + GAP));
	}

	/** The place under a point inside the overlay, or -1. */
	static int placeAt(int x, int y, int cell, TeamScreen.Board board) {
		x -= PAD;
		y -= PAD;
		int step = cell + GAP;
		if (x < 0 || y < 0 || x % step >= cell || y % step >= cell) return -1;
		int column = x / step, row = y / step;
		return column < board.columns && row < board.rows ? row * board.columns + column : -1;
	}

	static String stageLabel(int stage) {
		if (stage == UnlockedTile.SECRET) return "<col=b59af4>Secret tile</col></br>";
		if (stage == UnlockedTile.FINAL) return "<col=f0ca79>Final tile</col></br>";
		return "";
	}

	private static Color edge(int stage) {
		return stage == UnlockedTile.SECRET ? PURPLE : stage == UnlockedTile.FINAL ? GOLD : EDGE;
	}

	static String describe(TeamScreen.Cell cell) {
		if (cell == null) return "Not open yet";
		var tile = cell.tile;
		String name = tile.name.replace('<', '(').replace('>', ')');
		if (tile.done) return name + "</br><col=a0e7bc>Finished</col>";
		if (tile.value == null || tile.target == null) return name;
		return name + "</br><col=d7caeb>Team: " + String.format(Locale.ROOT, "%,d / %,d%s", tile.value, tile.target,
			BingoApiClient.unitSuffix(tile.unit)) + "</col>";
	}

	static void paint(Graphics2D graphics, TeamScreen.Board board, int cell, long now, boolean animations) {
		var g = (Graphics2D) graphics.create();
		try {
			var size = size(board, cell);
			g.setColor(BACK);
			g.fillRect(0, 0, size.width, size.height);
			g.setColor(edge(board.stage));
			g.drawRect(0, 0, size.width - 1, size.height - 1);
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			for (int place = 0; place < board.cells.length; place++) {
				int x = PAD + place % board.columns * (cell + GAP), y = PAD + place / board.columns * (cell + GAP);
				paintCell(g, board.cells[place], x, y, cell, board.lineAt[place], now, animations);
			}
		} finally {
			g.dispose();
		}
	}

	private static void paintCell(Graphics2D g, TeamScreen.Cell cell, int x, int y, int size, long lineAt, long now, boolean animations) {
		if (cell == null) {
			g.setColor(HIDDEN);
			g.fillRect(x, y, size, size);
			g.setColor(FAINT);
			g.setFont(FontManager.getRunescapeSmallFont());
			var metrics = g.getFontMetrics();
			g.drawString("?", x + (size - metrics.stringWidth("?")) / 2, y + (size + metrics.getAscent()) / 2 - 1);
			return;
		}
		boolean done = cell.tile.done;
		g.setColor(done ? DONE : OPEN);
		g.fillRect(x, y, size, size);
		drawIcon(g, cell.icon, x + 2, y + 2, size - 4, done);
		double progress = TeamScreen.progress(cell.tile);
		if (!done && progress > 0) {
			g.setColor(PURPLE);
			g.fillRect(x, y + size - 2, Math.max(1, (int) Math.round(size * progress)), 2);
		}
		g.setColor(done ? GOLD : EDGE);
		g.drawRect(x, y, size - 1, size - 1);
		double glow = Math.max(flash(cell.doneAt, TILE_FLASH_MS, now, animations), flash(lineAt, LINE_FLASH_MS, now, animations));
		if (glow > 0) {
			g.setColor(new Color(255, 215, 110, (int) (200 * glow)));
			g.fillRect(x, y, size, size);
			g.setColor(Color.WHITE);
			g.drawRect(x, y, size - 1, size - 1);
		}
	}

	/** 0 to 1: slow pulses that fade out. Without animations it is a steady light for the same time. */
	static double flash(long since, long length, long now, boolean animations) {
		long age = now - since;
		if (since == 0 || age < 0 || age >= length) return 0;
		return animations ? (1 - age / (double) length) * (0.55 + 0.45 * Math.cos(age / 160.0)) : 0.3;
	}

	private static void drawIcon(Graphics2D g, Icon icon, int x, int y, int size, boolean done) {
		if (icon == null || icon.getIconWidth() <= 0 || icon.getIconHeight() <= 0) {
			g.setColor(done ? GOLD : FAINT);
			int middle = size / 2, r = Math.max(2, size / 4);
			g.fillPolygon(new int[]{x + middle, x + middle + r, x + middle, x + middle - r},
				new int[]{y + middle - r, y + middle, y + middle + r, y + middle}, 4);
			return;
		}
		var image = (Graphics2D) g.create(x, y, size, size);
		try {
			double scale = Math.min(size / (double) icon.getIconWidth(), size / (double) icon.getIconHeight());
			image.translate((size - icon.getIconWidth() * scale) / 2, (size - icon.getIconHeight() * scale) / 2);
			image.scale(scale, scale);
			icon.paintIcon(null, image, 0, 0);
		} finally {
			image.dispose();
		}
	}
}
