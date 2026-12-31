package com.soulrend;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;
import net.runelite.api.Client;
import net.runelite.api.Perspective;
import net.runelite.api.Point;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.OverlayUtil;

/** Fireworks around the player's own character, and "gz" from a teammate above it. Drawn on top, only for this player. */
final class CelebrationOverlay extends Overlay {
	static final int TILE = 1, LINE = 2, BOARD = 3;
	static final long ROCKET_MS = 1500, ROCKET_GAP_MS = 260, CHEER_MS = 3500;
	private static final int SPARKS = 18, MAX_CHEERS = 5;
	private static final Color[] COLORS = {new Color(0xf0ca79), new Color(0xb59af4), new Color(0xa0e7bc), new Color(0x92c5f5)};

	private final Client client;
	private final SoulrendConfig config;
	private final FightQuiet fight;
	private final Runnable cheerSound;
	private final Deque<String> cheers = new ArrayDeque<>();
	private long startedAt, seed, cheerAt;
	private int rockets;

	CelebrationOverlay(Client client, SoulrendConfig config, FightQuiet fight, Runnable cheerSound) {
		this.client = client;
		this.config = config;
		this.fight = fight;
		this.cheerSound = cheerSound;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	/** Client thread. Nothing starts during a fight. */
	void burst(int size, boolean own) {
		long now = System.currentTimeMillis();
		if (config.popupEffects() != PopupEffects.FIREWORKS || !PopupMood.animates(config) || fight.fighting(now)) return;
		boolean party = PopupMood.party(config);
		if (size == TILE && !own && !party) return;
		rockets = rockets(size, party);
		startedAt = seed = now;
	}

	static int rockets(int size, boolean party) { return (size == BOARD ? 9 : size == LINE ? 5 : 2) * (party ? 2 : 1); }

	void cheer(String from) {
		if (cheers.size() < MAX_CHEERS) cheers.add(from);
	}

	void clear() {
		rockets = 0;
		cheers.clear();
		cheerAt = 0;
	}

	@Override public Dimension render(Graphics2D g) {
		if (rockets == 0 && cheers.isEmpty()) return null;
		long now = System.currentTimeMillis();
		var me = client.getLocalPlayer();
		if (me == null || fight.fighting(now)) {
			rockets = 0;
			cheerAt = 0;
			return null;
		}
		var at = me.getLocalLocation();
		if (rockets > 0) {
			Point middle = Perspective.localToCanvas(client, at, client.getTopLevelWorldView().getPlane(), me.getLogicalHeight() + 60);
			if (now - startedAt > ROCKET_MS + rockets * ROCKET_GAP_MS) rockets = 0;
			else if (middle != null) paintRockets(g, middle.getX(), middle.getY(), now - startedAt, rockets, seed);
		}
		if (!cheers.isEmpty()) {
			if (cheerAt == 0) {
				cheerAt = now;
				cheerSound.run();
			}
			long age = now - cheerAt;
			if (age >= CHEER_MS) {
				cheers.poll();
				cheerAt = 0;
				return null;
			}
			String text = "gz from " + cheers.peek() + "!";
			g.setFont(FontManager.getRunescapeBoldFont());
			Point where = me.getCanvasTextLocation(g, text, me.getLogicalHeight() + 40);
			if (where != null) OverlayUtil.renderTextLocation(g,
				new Point(where.getX(), where.getY() - (PopupMood.animates(config) ? (int) (age / 90) : 0)), text, COLORS[0]);
		}
		return null;
	}

	/** The same picture for the same seed and time, so nothing is kept between frames. */
	static void paintRockets(Graphics2D graphics, int x, int y, long elapsed, int rockets, long seed) {
		var g = (Graphics2D) graphics.create();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			for (int rocket = 0; rocket < rockets; rocket++) {
				long age = elapsed - rocket * ROCKET_GAP_MS;
				if (age < 0 || age >= ROCKET_MS) continue;
				var random = new Random(seed * 31 + rocket);
				int bx = x + random.nextInt(161) - 80, by = y + random.nextInt(91) - 60;
				Color color = COLORS[random.nextInt(COLORS.length)];
				double t = age / (double) ROCKET_MS, out = 1 - Math.pow(1 - t, 3);
				g.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), (int) (255 * (1 - t))));
				for (int spark = 0; spark < SPARKS; spark++) {
					double angle = 2 * Math.PI * spark / SPARKS + random.nextDouble() * 0.2;
					double reach = (28 + random.nextInt(22)) * out;
					int size = t < 0.5 ? 4 : 3;
					g.fillOval((int) (bx + Math.cos(angle) * reach) - size / 2,
						(int) (by + Math.sin(angle) * reach + 26 * t * t) - size / 2, size, size);
				}
			}
		} finally {
			g.dispose();
		}
	}
}
