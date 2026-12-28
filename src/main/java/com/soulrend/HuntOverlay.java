package com.soulrend;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;

/** Role, clock and warnings of the round this player is in. Never reads the network while rendering. */
final class HuntOverlay extends OverlayPanel {
	private final HuntClient hunts;

	HuntOverlay(HuntClient hunts) {
		this.hunts = hunts;
		setPosition(OverlayPosition.TOP_LEFT);
	}

	@Override public Dimension render(Graphics2D graphics) {
		HuntRound round = hunts.round();
		if (round == null || round.me == null || round.finished()) return null;
		var lines = panelComponent.getChildren();
		lines.add(TitleComponent.builder().text(round.hider() ? "You hide" : "You seek").build());
		long left = round.secondsLeft(System.currentTimeMillis());
		lines.add(LineComponent.builder().left(HuntPanel.phase(round)).right(left < 0 ? "" : HuntPanel.clock(left)).build());
		if (round.me.guesses_left != null && round.mayFind())
			lines.add(LineComponent.builder().left("Guesses left").right(String.valueOf(round.me.guesses_left)).build());
		for (String warning : new String[]{hunts.place(), hunts.notice()})
			if (!warning.isEmpty()) lines.add(LineComponent.builder().left(warning).leftColor(Color.ORANGE).build());
		return super.render(graphics);
	}
}
