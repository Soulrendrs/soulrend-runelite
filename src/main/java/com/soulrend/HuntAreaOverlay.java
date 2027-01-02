package com.soulrend;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.util.function.Supplier;
import net.runelite.api.Client;
import net.runelite.api.Constants;
import net.runelite.api.Perspective;
import net.runelite.api.Point;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * The border of the area a round is played in, for every game: a low see-through wall in the world, or a line on the
 * minimap. It only shows the event's own rule. It reads the player's own position, sends nothing and blocks nothing.
 */
final class HuntAreaOverlay extends Overlay {
	private static final Color GOLD = new Color(0xf0ca79), RED = new Color(0xff4b3e);
	/** Tiles around the player in which the wall is drawn, and from which on it warns. */
	static final int REACH = 32, CLOSE = 3;
	/** What fits on the minimap, in tiles. */
	private static final int MINIMAP = 16;
	private static final int TILE = Perspective.LOCAL_TILE_SIZE, WALL = 200;

	private final Client client;
	private final Supplier<HuntRound> rounds;
	private final boolean minimap;

	HuntAreaOverlay(Client client, Supplier<HuntRound> rounds, boolean minimap) {
		this.client = client;
		this.rounds = rounds;
		this.minimap = minimap;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(minimap ? OverlayLayer.ABOVE_WIDGETS : OverlayLayer.ABOVE_SCENE);
	}

	@Override public Dimension render(Graphics2D graphics) {
		HuntRound round = rounds.get();
		HuntRound.Area area = round == null ? null : round.border();
		var me = client.getLocalPlayer();
		WorldView view = client.getTopLevelWorldView();
		// Inside an instance, such as a house, the same coordinates are somewhere else.
		if (area == null || me == null || view == null || view.isInstance() || me.getWorldView() != view) return null;
		LocalPoint at = me.getLocalLocation();
		int x = at.getSceneX() + view.getBaseX(), y = at.getSceneY() + view.getBaseY();
		Color color = area.inside(x, y) < CLOSE ? RED : GOLD;
		var g = (Graphics2D) graphics.create();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			// The border runs along the outer edge of the last tiles that are still inside.
			// Where two boxes of a region overlap there is no border: the next tile is inside too.
			for (HuntRound.Area box : area.boxes()) {
				int top = box.max_y + 1, right = box.max_x + 1;
				for (int i = Math.max(box.min_x, x - REACH); i <= Math.min(box.max_x, x + REACH); i++) {
					if (Math.abs(box.min_y - y) <= REACH && area.inside(i, box.min_y - 1) < 0) side(g, view, color, i, box.min_y, i + 1, box.min_y, x, y);
					if (Math.abs(top - y) <= REACH && area.inside(i, top) < 0) side(g, view, color, i, top, i + 1, top, x, y);
				}
				for (int i = Math.max(box.min_y, y - REACH); i <= Math.min(box.max_y, y + REACH); i++) {
					if (Math.abs(box.min_x - x) <= REACH && area.inside(box.min_x - 1, i) < 0) side(g, view, color, box.min_x, i, box.min_x, i + 1, x, y);
					if (Math.abs(right - x) <= REACH && area.inside(right, i) < 0) side(g, view, color, right, i, right, i + 1, x, y);
				}
			}
		} finally {
			g.dispose();
		}
		return null;
	}

	/** One tile of the border, between two corners of tiles. */
	private void side(Graphics2D g, WorldView view, Color color, int x1, int y1, int x2, int y2, int myX, int myY) {
		LocalPoint from = corner(view, x1, y1), to = corner(view, x2, y2);
		if (from == null || to == null) return;
		if (minimap) {
			if (!onMinimap(from) || !onMinimap(to)) return;
			Point a = Perspective.localToMinimap(client, from), b = Perspective.localToMinimap(client, to);
			if (a == null || b == null) return;
			g.setColor(color);
			g.setStroke(new BasicStroke(2));
			g.drawLine(a.getX(), a.getY(), b.getX(), b.getY());
			return;
		}
		int plane = view.getPlane();
		Point a = Perspective.localToCanvas(client, from, plane), b = Perspective.localToCanvas(client, to, plane);
		Point c = Perspective.localToCanvas(client, to, plane, WALL), d = Perspective.localToCanvas(client, from, plane, WALL);
		if (a == null || b == null || c == null || d == null) return;
		// Clear close by, faint far away, so it never hides the game.
		int away = Math.max(Math.abs(x1 - myX), Math.abs(y1 - myY));
		double near = 1 - Math.min(1, away / (double) REACH);
		g.setColor(alpha(color, 28 + 62 * near));
		g.fill(new Polygon(new int[]{a.getX(), b.getX(), c.getX(), d.getX()}, new int[]{a.getY(), b.getY(), c.getY(), d.getY()}, 4));
		g.setStroke(new BasicStroke(1));
		g.setColor(alpha(color, 70 + 110 * near));
		g.drawLine(d.getX(), d.getY(), c.getX(), c.getY());
		g.setStroke(new BasicStroke(away < 12 ? 3 : 2));
		g.setColor(alpha(color, 130 + 125 * near));
		g.drawLine(a.getX(), a.getY(), b.getX(), b.getY());
	}

	private boolean onMinimap(LocalPoint point) {
		return client.getLocalPlayer().getLocalLocation().distanceTo(point) < MINIMAP * TILE;
	}

	private static Color alpha(Color color, double alpha) {
		return new Color(color.getRed(), color.getGreen(), color.getBlue(), (int) Math.min(255, alpha));
	}

	/** The south-west corner of a tile, or null when it is not loaded. */
	private static LocalPoint corner(WorldView view, int x, int y) {
		int sceneX = x - view.getBaseX(), sceneY = y - view.getBaseY();
		return sceneX < 1 || sceneY < 1 || sceneX >= Constants.SCENE_SIZE || sceneY >= Constants.SCENE_SIZE ? null
			: new LocalPoint(sceneX * TILE, sceneY * TILE, view);
	}
}
