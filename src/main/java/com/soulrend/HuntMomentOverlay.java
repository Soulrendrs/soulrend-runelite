package com.soulrend;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics2D;
import java.util.function.Consumer;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayPosition;

/** The clock of a round in large words: 3-2-1, "Go!" for seekers and "Stay put!" for hiders. Hands all other news to the popups. The same for every game. */
final class HuntMomentOverlay extends Overlay {
	static final long SHOW_MS = 3000;
	static final int WIDTH = 300, HEIGHT = 74;
	private static final Color GOLD = new Color(0xf0ca79), PARCHMENT = new Color(0xfff7e9);

	private final HuntClient hunts;
	private final Consumer<HuntNews> tell;
	private HuntNews shown;
	private long shownAt, startedRound, ticking = -1;

	HuntMomentOverlay(HuntClient hunts, Consumer<HuntNews> tell) {
		this.hunts = hunts;
		this.tell = tell;
		setPosition(OverlayPosition.TOP_CENTER);
	}

	@Override public Dimension render(Graphics2D g) {
		long now = System.currentTimeMillis();
		follow(hunts.round(), hunts.nextNews(), now);
		for (HuntNews more = hunts.nextNews(); more != null; more = hunts.nextNews()) follow(hunts.round(), more, now);
		if (shown == null) return null;
		if (now - shownAt >= SHOW_MS) {
			shown = null;
			return null;
		}
		paint(g, shown, now - shownAt);
		return new Dimension(WIDTH, HEIGHT);
	}

	/** Decides what is on screen. The clock runs here, so 3-2-1 doesn't wait for the website. */
	HuntNews follow(HuntRound round, HuntNews news, long now) {
		if (news != null && (news.kind != HuntNews.Kind.ROUND_START || startedRound != news.round)) show(news, now);
		long left = round == null || round.me == null ? -1 : round.secondsLeft(now);
		if (left != ticking) {
			if (left >= 1 && left <= 3) show(new HuntNews(HuntNews.Kind.COUNTDOWN_TICK, round.round.id, String.valueOf(left),
				round.seeking() ? "Time is almost up" : round.hider() ? "Stay in your spot" : "Get ready to seek"), now);
			else if (left == 0 && ticking == 1 && round.hiding()) {
				startedRound = round.round.id;
				show(HuntNews.started(round), now);
			}
			ticking = left;
		}
		return shown;
	}

	private void show(HuntNews news, long now) {
		tell.accept(news);
		if (!news.words()) return;
		shown = news;
		shownAt = now;
	}

	static void paint(Graphics2D graphics, HuntNews news, long age) {
		var g = (Graphics2D) graphics.create();
		try {
			long rest = SHOW_MS - age;
			if (rest < 400) g.setComposite(AlphaComposite.SrcOver.derive(Math.max(0f, rest / 400f)));
			Font bold = FontManager.getRunescapeBoldFont();
			// Whole steps of the pixel font, so it stays sharp.
			center(g, news.title, bold.deriveFont(bold.getSize2D() * 3), 42, GOLD, 2);
			center(g, news.line, bold, 66, PARCHMENT, 1);
		} finally {
			g.dispose();
		}
	}

	private static void center(Graphics2D g, String text, Font font, int y, Color color, int shadow) {
		if (text == null || text.isEmpty()) return;
		g.setFont(font);
		int x = (WIDTH - g.getFontMetrics().stringWidth(text)) / 2;
		g.setColor(Color.BLACK);
		g.drawString(text, x + shadow, y + shadow);
		g.setColor(color);
		g.drawString(text, x, y);
	}
}
