package com.soulrend;

import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.client.ui.overlay.*;

import javax.inject.Inject;
import java.awt.*;
import java.util.*;
import java.util.List;

/** Shows the bingo cards one by one, top centre, and keeps them clear of the game's own popup. */
public class BingoClogBannerOverlay extends Overlay {
	final BingoBannerQueue bingoCards = new BingoBannerQueue();

	@Inject
	Client client;

	@Inject
	TileIcons icons;

	@Inject
	SoulrendConfig config;

	BingoBannerQueue.Card lastBingoCard;

	@Inject
	BingoClogBannerOverlay(SoulrendPlugin plugin) {
		super(plugin);
		setPosition(OverlayPosition.TOP_CENTER);
		setPriority(OverlayPriority.HIGHEST);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
	}

	/** Client thread, when the signed-in player changes. */
	void clear() {
		bingoCards.clear();
		lastBingoCard = null;
	}

	@Override public Dimension render(Graphics2D g) {
		var now = System.currentTimeMillis();
		var bingo = bingoCards.current(now);
		if (bingo == null) {
			lastBingoCard = null;
			return null;
		}
		if (lastBingoCard != bingo) {
			lastBingoCard = bingo;
			if (bingo.icon == null) icons.load(bingo.itemId, bingo.skill, bingo.iconPath, icon -> bingo.icon = icon);
			for (var picture : bingo.pictures.subList(0, Math.min(BingoCompletionCard.MAX_PICTURES, bingo.pictures.size())))
				if (picture.icon == null) icons.load(picture.itemId, picture.skill, picture.iconPath, icon -> picture.icon = icon);
		}
		double scale = config == null ? 1.0 : Math.max(75, Math.min(150, config.bingoPopupScale())) / 100.0;
		int width = (int) Math.ceil(BingoCompletionCard.WIDTH * scale);
		int height = (int) Math.ceil(BingoCompletionCard.height(g, bingo) * scale);
		var cardGraphics = (Graphics2D) g.create();
		try {
			var offset = dodge(width, height);
			if (offset != null) cardGraphics.translate(offset.x, offset.y);
			cardGraphics.scale(scale, scale);
			BingoCompletionCard.paint(cardGraphics, bingo, bingoCards.elapsed(now),
				config == null || PopupMood.animates(config));
		} finally {
			cardGraphics.dispose();
		}
		return new Dimension(width, height);
	}

	/** The game's collection log popup (restyled or not) sits top centre too: when it would cover the
	 *  banner, the banner goes left of it (the right is minimap and orbs), else right, else under it. */
	Point dodge(int width, int height) {
		var w = client.getWidget(InterfaceID.NotificationDisplay.CONTENT);
		var me = getBounds();
		if (w == null || w.isHidden() || me == null) return null;
		var b = w.getBounds();
		// Restyle plugins draw it about twice the widget's size around the same centre: keep clear of that.
		var p = new Rectangle(b.x - b.width / 2, b.y, b.width * 2, b.height * 2);
		if (!p.intersects(me.x, me.y, width, height)) return null;
		int gap = 12, vx = client.getViewportXOffset(), right = p.x + p.width + gap;
		if (p.x - gap - vx >= width) return new Point(p.x - gap - width - me.x, p.y - me.y);
		if (vx + client.getViewportWidth() - right >= width) return new Point(right - me.x, p.y - me.y);
		return new Point(0, p.y + p.height + gap - me.y);
	}

	/** Greedy word-wrap into at most {@code maxLines} lines that each fit {@code maxWidth}, at the full font
	 *  size (the RS bitmap font pixelates when scaled, so we wrap rather than shrink); any overflow past
	 *  the last line is folded into it, and every kept line is ellipsised if it still overflows (covers a
	 *  lone over-long word too). No text, no lines. */
	static List<String> wrap(String text, FontMetrics fm, int maxWidth, int maxLines) {
		var lines = new ArrayList<String>();
		if (text == null
 || text.isEmpty()) return lines;
		if (maxWidth <= 0 || fm.stringWidth(text) <= maxWidth) {
			lines.add(text);
			return lines;
		}
		var line = new StringBuilder();
		for (var word : text.split("\\s+")) {
			var trial = line.length() == 0 ? word : line + " " + word;
			if (fm.stringWidth(trial) <= maxWidth) {
				line.setLength(0);
				line.append(trial);
				continue;
			}
			if (line.length() > 0) {
				lines.add(line.toString());
				line.setLength(0);
			}
			line.append(word);
		}
		if (line.length() > 0) lines.add(line.toString());
		if (lines.size() > maxLines) {
			// Fold every line past the cap into the last kept line (it gets ellipsised below).
			var tail = new StringBuilder(lines.get(maxLines - 1));
			for (int i = maxLines; i < lines.size(); i++) tail.append(' ').append(lines.get(i));
			lines = new ArrayList<>(lines.subList(0, maxLines - 1));
			lines.add(tail.toString());
		}
		for (int i = 0; i < lines.size(); i++) {
			if (fm.stringWidth(lines.get(i)) > maxWidth) lines.set(i, truncate(lines.get(i), fm, maxWidth));
		}
		return lines;
	}

	/** Trims {@code text} with a trailing ellipsis so it fits within {@code maxWidth} px. */
	static String truncate(String text, FontMetrics fm, int maxWidth) {
		if (maxWidth <= 0 || fm.stringWidth(text) <= maxWidth) return text;
		var ellipsis = "...";
		int ellipsisW = fm.stringWidth(ellipsis);
		int end = text.length();
		while (end > 0 && fm.stringWidth(text.substring(0, end)) + ellipsisW > maxWidth) end--;
		return end <= 0 ? ellipsis : text.substring(0, end).trim() + ellipsis;
	}
}
