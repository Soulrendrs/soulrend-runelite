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
	private static final int PICTURE = 160;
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
		Object now = round == null ? "" : java.util.List.of(round.token, warnings, hunts.spot.changes());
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
		if (round.round.next_round_epoch != null && round.finished()) role.add(visuals.body(
			round.round.next_area_name == null || round.round.next_area_name.isEmpty() ? "Next round starts in"
				: "Next round in " + round.round.next_area_name + " starts in"));
		if (round.hiding() || round.seeking() || round.round.next_round_epoch != null && round.finished()) role.add(clock);
		if (!round.where().isEmpty() && !round.finished()) role.add(visuals.body(round.where()));
		JComponent extra = game != null && round.hider() && (round.setup() || round.hiding()) ? game.panel(visuals) : null;
		String tip = extra != null || game == null || round.me == null || round.finished() || round.out() ? "" : game.tip(round.hider() && !round.me.can_seek);
		// Their tip is about finding a spot or a disguise, and that time is over.
		if (round.seeking() && round.hider() && !round.me.can_seek && !tip.isEmpty()) tip = "Stay in your spot.";
		if (round.hiding() && round.me != null && !round.hider()) tip = HuntNews.WAIT;
		if (!tip.isEmpty()) {
			role.add(Box.createVerticalStrut(4));
			role.add(visuals.body(tip));
		}
		if (round.mayGetReady()) {
			role.add(Box.createVerticalStrut(6));
			role.add(visuals.wideButton("I'm ready", hunts::pressReady));
		} else if (round.hiding() && round.hider() && round.me.ready != null)
			role.add(visuals.body("You're ready. Stay in your spot.", VisualComponents.State.SUCCESS));
		if (round.finished() && round.me != null && round.me.points != null)
			role.add(visuals.body(round.me.points == 1 ? "You scored 1 point" : "You scored " + round.me.points + " points", VisualComponents.State.SUCCESS));
		if (!round.standing().isEmpty()) role.add(visuals.body("You are " + round.standing()));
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
		if (hunts.mayShowSpot()) {
			rows.add(Box.createVerticalStrut(10));
			rows.add(spot(round));
		}
		if (!round.hints.isEmpty()) {
			rows.add(Box.createVerticalStrut(10));
			rows.add(visuals.heading("Hints"));
			for (HuntRound.Hint hint : round.hints)
				rows.add(visuals.body((hint.about == null || hint.about.isEmpty() ? "" : hint.about + ": ") + hint.text));
		}
		rows.add(Box.createVerticalStrut(10));
		rows.add(visuals.heading("Hiders"));
		for (HuntRound.Player player : round.players) {
			if (!"hider".equals(player.role)) continue;
			rows.add(visuals.body(player.name + state(player),
				player.found ? VisualComponents.State.SUCCESS : "pending".equals(player.claim) ? VisualComponents.State.WARNING
					: VisualComponents.State.NEUTRAL));
			var picture = player.picture == null ? null : hunts.spot.of(player.id);
			if (picture != null) {
				rows.add(visuals.artwork(picture, "Part of the spot of " + player.name, PICTURE));
				rows.add(Box.createVerticalStrut(6));
			}
		}
		rows.add(Box.createVerticalStrut(10));
		return rows;
	}

	private static String state(HuntRound.Player player) {
		return player.found ? player.finder().isEmpty() ? " · found" : " · found by " + player.finder()
			: "pending".equals(player.claim) ? " · waiting for a check" : "rejected".equals(player.claim) ? " · find not accepted"
			: player.left ? " · gone, no longer counts" : player.online == null ? "" : presence(player.online);
	}

	private static String presence(String online) {
		return "offline".equals(online) ? " · logged out" : "away".equals(online) ? " · not in the right place"
			: "here".equals(online) || "online".equals(online) ? " · online" : "";
	}

	/** A hider's own picture: they see it before anyone else does. */
	private JComponent spot(HuntRound round) {
		JPanel card = visuals.card();
		card.add(visuals.heading("Picture of your spot"));
		var preview = hunts.spot.preview();
		if (preview != null) {
			card.add(visuals.body("Seekers start with this:"));
			card.add(visuals.artwork(HuntSpot.first(preview), "What seekers see first", PICTURE));
			card.add(Box.createVerticalStrut(4));
			card.add(visuals.body("It slowly zooms out to this:"));
			card.add(visuals.artwork(preview, "What seekers see at the end", PICTURE));
			card.add(Box.createVerticalStrut(6));
			card.add(visuals.wideButton("Show it to the seekers", hunts::showSpot));
			card.add(Box.createVerticalStrut(4));
			card.add(visuals.wideButton("Take another one", hunts::takeSpot));
			card.add(Box.createVerticalStrut(4));
			card.add(visuals.wideButton("Don't show it", hunts::dropSpot));
			return card;
		}
		card.add(round.me.shows_spot ? visuals.body("Seekers can see it. It zooms out over time.", VisualComponents.State.SUCCESS)
			: visuals.body("Optional. Seekers see a tiny part that slowly zooms out. You are not in it, and you see it first."));
		card.add(Box.createVerticalStrut(6));
		card.add(visuals.wideButton(round.me.shows_spot ? "Take a new picture" : "Take a picture", hunts::takeSpot));
		if (round.me.shows_spot) {
			card.add(Box.createVerticalStrut(4));
			card.add(visuals.wideButton("Stop showing it", hunts::hideSpot));
		}
		return card;
	}
}
