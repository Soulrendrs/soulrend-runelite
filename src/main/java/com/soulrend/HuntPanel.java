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

	/** What the clock counts down to for this player. */
	static String phase(HuntRound round) {
		boolean seeks = round.me != null && (!round.hider() || round.me.can_seek);
		return round.setup() ? "Starts soon"
			: round.hiding() ? round.me == null ? "Seeking starts in" : seeks ? "You seek in" : "Time to hide"
			: round.seeking() ? round.hider() && !seeks && !round.out() ? "Stay hidden for" : seeks ? "Time left to seek" : "Time left"
			: round.round.no_guesses ? "All guesses are used" : "Round over";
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
			add(round == null ? visuals.message("No round yet", "Your round shows here as soon as it starts.",
				VisualComponents.State.NEUTRAL) : content(round), BorderLayout.CENTER);
			revalidate();
			repaint();
		}
		if (round != null && clock != null) {
			long left = round.secondsLeft(System.currentTimeMillis());
			if (round.finished()) left = round.secondsToNext(System.currentTimeMillis());
			clock.setText(left < 0 ? "" : left == 0 && round.finished() ? "Any moment now" : clock(left));
		}
	}

	private JComponent content(HuntRound round) {
		HuntGame game = hunts.game();
		JPanel rows = visuals.stack();
		rows.setOpaque(false);
		JPanel role = visuals.card();
		role.add(visuals.heading(HuntOverlay.role(round)));
		role.add(visuals.body("Round " + round.round.number + " · " + phase(round)));
		clock = visuals.label("", visuals.boldFont().deriveFont(visuals.boldFont().getSize2D() * 2), visuals.theme().text);
		if (round.round.next_round_epoch != null && round.finished()) role.add(visuals.body("Next round starts in"));
		if (round.hiding() || round.seeking() || round.round.next_round_epoch != null && round.finished()) role.add(clock);
		if (!round.where().isEmpty()) role.add(visuals.body(round.where()));
		JComponent extra = game != null && round.hider() && (round.setup() || round.hiding()) ? game.panel(visuals) : null;
		String tip = extra != null || game == null || round.me == null || round.finished() || round.out() ? "" : game.tip(round.hider() && !round.me.can_seek);
		if (round.hiding() && round.me != null && !round.hider()) tip = HuntNews.WAIT;
		if (!tip.isEmpty()) {
			role.add(Box.createVerticalStrut(4));
			role.add(visuals.body(tip));
		}
		if (round.mayGetReady()) {
			role.add(Box.createVerticalStrut(6));
			role.add(visuals.wideButton("I'm ready", hunts::pressReady));
		} else if (round.hiding() && round.hider() && round.me.ready != null)
			role.add(visuals.status("You're ready. Stay in your spot.", VisualComponents.State.SUCCESS));
		if (round.finished() && round.me != null && round.me.points != null)
			role.add(visuals.status(round.me.points == 1 ? "You scored 1 point" : "You scored " + round.me.points + " points", VisualComponents.State.SUCCESS));
		rows.add(role);
		for (String warning : new String[]{hunts.place(), hunts.notice()})
			if (!warning.isEmpty()) {
				rows.add(Box.createVerticalStrut(6));
				rows.add(visuals.message(warning, "", VisualComponents.State.WARNING));
			}
		if (extra != null) {
			rows.add(Box.createVerticalStrut(10));
			rows.add(extra);
		}
		if (!round.hints.isEmpty()) {
			rows.add(Box.createVerticalStrut(10));
			rows.add(visuals.heading("Hints"));
			for (HuntRound.Hint hint : round.hints)
				rows.add(visuals.body((hint.about == null || hint.about.isEmpty() ? "" : hint.about + ": ") + hint.text));
		}
		rows.add(Box.createVerticalStrut(10));
		rows.add(visuals.heading("Hiders"));
		for (HuntRound.Player player : round.players)
			if ("hider".equals(player.role)) rows.add(visuals.status(player.name + state(player),
				player.found ? VisualComponents.State.SUCCESS : "pending".equals(player.claim) ? VisualComponents.State.WARNING
					: VisualComponents.State.NEUTRAL));
		rows.add(Box.createVerticalStrut(10));
		return rows;
	}

	private static String state(HuntRound.Player player) {
		return player.found ? player.finder().isEmpty() ? " · found" : " · found by " + player.finder()
			: "pending".equals(player.claim) ? " · waiting for a check" : "rejected".equals(player.claim) ? " · find not accepted" : "";
	}
}
