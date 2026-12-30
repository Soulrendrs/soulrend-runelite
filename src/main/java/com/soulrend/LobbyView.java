package com.soulrend;

import com.soulrend.overhaul.visual.*;
import java.awt.*;
import java.util.Locale;
import java.util.Objects;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/**
 * What the sidebar shows while there is no event list: one card in the companion's own look, with one
 * short line and the one button that helps. {@link SoulrendSidebarPanel} owns the sign-in itself.
 */
final class LobbyView extends JPanel {
	enum State {
		SIGNED_OUT("Connect to Soulrend", "See your events, boards and messages right here in RuneLite."),
		STARTING("Opening the website", "One moment…"),
		CODE("Enter this code", "Type it on the page that just opened in your browser."),
		LOGGED_OUT("You're connected", "Log in to the game to see your events."),
		FINDING("Loading your events", "One moment…"),
		PAUSED("This character is paused", "Nothing is sent to Soulrend while you play it on this computer."),
		UNREACHABLE("Can't reach Soulrend", "The website isn't answering right now. We'll keep trying.");

		final String title, message;
		State(String title, String message) { this.title = title; this.message = message; }
	}

	private final SoulrendSidebarPanel owner;
	private final VisualComponents visuals;
	private final JLabel expiry;
	private String shown;

	LobbyView(SoulrendSidebarPanel owner, VisualComponents visuals) {
		super(new BorderLayout());
		this.owner = owner;
		this.visuals = visuals;
		setOpaque(false);
		setAlignmentX(LEFT_ALIGNMENT);
		expiry = visuals.label("", Ui.SMALL, visuals.theme().muted);
	}

	/** Draws the card again only when it says something else, so a poll never takes the focus off a button. */
	void show(State state, String note, String code) {
		String key = state + "|" + note + "|" + code;
		if (key.equals(shown)) return;
		shown = key;
		removeAll();
		JPanel card = visuals.card();
		card.add(visuals.label(state.title, visuals.boldFont(), visuals.theme().text));
		card.add(Box.createVerticalStrut(3));
		card.add(quiet(state.message));
		boolean problem = note != null && !note.isEmpty();
		if (problem) {
			card.add(Box.createVerticalStrut(6));
			card.add(quiet(note));
		}
		switch (state) {
			case SIGNED_OUT:
				action(card, "Connect to Soulrend", owner::startSignIn);
				card.add(Box.createVerticalStrut(8));
				card.add(quiet("Opens " + SetupNudge.SITE_HOST + " in your browser."));
				break;
			case STARTING:
				action(card, "Cancel", owner::cancelSignIn);
				break;
			case CODE:
				card.add(Box.createVerticalStrut(10));
				card.add(code(code));
				action(card, "Open the page again", owner::reopenSignIn);
				card.add(Box.createVerticalStrut(6));
				card.add(visuals.wideButton("Cancel", owner::cancelSignIn));
				card.add(Box.createVerticalStrut(8));
				card.add(expiry);
				break;
			case LOGGED_OUT:
				action(card, "Open Soulrend website", owner::openWebsite);
				break;
			case PAUSED:
				action(card, "Track this character", owner::onAccountButton);
				break;
			case UNREACHABLE:
				action(card, "Try again", () -> owner.refresh(true));
				break;
			default:
		}
		add(card, BorderLayout.CENTER);
		revalidate();
		repaint();
	}

	void expiresIn(long seconds) {
		expiry.setText(String.format(Locale.ROOT, "Code works for another %d:%02d", seconds / 60, seconds % 60));
	}

	private void action(JPanel card, String text, Runnable run) {
		card.add(Box.createVerticalStrut(10));
		card.add(visuals.wideButton(text, run));
	}

	private JTextArea quiet(String text) {
		JTextArea line = visuals.body(Ui.fontSafe(text));
		line.setForeground(visuals.theme().muted);
		return line;
	}

	private JLabel code(String code) {
		VisualTheme theme = visuals.theme();
		JLabel label = visuals.label(Objects.toString(code, ""), new Font(Font.MONOSPACED, Font.BOLD, 22), theme.text);
		label.setHorizontalAlignment(SwingConstants.CENTER);
		label.setOpaque(true);
		label.setBackground(theme.background);
		label.setBorder(new EmptyBorder(8, 6, 8, 6));
		label.setMaximumSize(new Dimension(Integer.MAX_VALUE, label.getPreferredSize().height));
		label.getAccessibleContext().setAccessibleName("Your code: " + code);
		return label;
	}
}
