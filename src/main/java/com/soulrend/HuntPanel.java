package com.soulrend;

import com.soulrend.overhaul.EventKey;
import com.soulrend.overhaul.visual.VisualComponents;
import java.awt.BorderLayout;
import java.util.Objects;
import javax.swing.Box;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

/** The running round on an event's page in the sidebar, the same for every hunt. Swing thread only. */
final class HuntPanel extends JPanel {
	private final HuntClient hunts;
	private final EventKey event;
	private final VisualComponents visuals;
	private JLabel clock;
	private Object shown;

	HuntPanel(HuntClient hunts, EventKey event, VisualComponents visuals) {
		super(new BorderLayout());
		this.hunts = hunts;
		this.event = event;
		this.visuals = visuals;
		setOpaque(false);
		setAlignmentX(LEFT_ALIGNMENT);
		refresh();
	}

	static String phase(HuntRound round) {
		return round.setup() ? "Starts soon" : round.hiding() ? "Time to hide" : round.seeking() ? "Time to seek" : "Round over";
	}

	static String clock(long seconds) { return String.format("%d:%02d", seconds / 60, seconds % 60); }

	/** Every second. Rebuilds only when something other than the clock changed. */
	void refresh() {
		HuntRound current = hunts.round();
		HuntRound round = current != null && event.equals(current.key()) ? current : null;
		String warnings = round == null ? "" : hunts.place() + "\n" + hunts.notice();
		Object now = round == null ? "" : java.util.List.of(round.token, warnings);
		if (!Objects.equals(now, shown)) {
			shown = now;
			removeAll();
			add(round == null ? visuals.message("No round yet", "Your round shows here once staff set one up.",
				VisualComponents.State.NEUTRAL) : content(round), BorderLayout.CENTER);
			revalidate();
			repaint();
		}
		if (round != null && clock != null) {
			long left = round.secondsLeft(System.currentTimeMillis());
			clock.setText(left < 0 ? "" : clock(left));
		}
	}

	private JComponent content(HuntRound round) {
		JPanel rows = visuals.stack();
		rows.setOpaque(false);
		String role = round.me == null ? "You are not in this round" : round.hider() ? "You are hiding" : "You are seeking";
		rows.add(visuals.message(role, "Round " + round.round.number + " · " + phase(round), VisualComponents.State.SUCCESS));
		clock = visuals.heading("");
		rows.add(clock);
		String where = (round.round.area_name == null ? "" : round.round.area_name)
			+ (round.round.world == null ? "" : (round.round.area_name == null || round.round.area_name.isEmpty() ? "" : " · ")
				+ "World " + round.round.world);
		if (!where.isEmpty()) rows.add(visuals.body(where));
		for (String warning : new String[]{hunts.place(), hunts.notice()})
			if (!warning.isEmpty()) rows.add(visuals.message(warning, "", VisualComponents.State.WARNING));
		HuntGame game = hunts.game();
		if (game != null && round.hider() && (round.setup() || round.hiding())) {
			JComponent extra = game.panel(visuals);
			if (extra != null) rows.add(extra);
		}
		rows.add(Box.createVerticalStrut(8));
		rows.add(visuals.heading("Hiders"));
		for (HuntRound.Player player : round.players)
			if ("hider".equals(player.role)) rows.add(visuals.status(player.name + (player.found ? " · found" : ""),
				player.found ? VisualComponents.State.SUCCESS : VisualComponents.State.NEUTRAL));
		if (!round.hints.isEmpty()) {
			rows.add(Box.createVerticalStrut(8));
			rows.add(visuals.heading("Hints"));
			for (HuntRound.Hint hint : round.hints)
				rows.add(visuals.body((hint.about == null || hint.about.isEmpty() ? "" : hint.about + ": ") + hint.text));
		}
		rows.add(Box.createVerticalStrut(8));
		return rows;
	}
}
