package com.soulrend;

import com.soulrend.overhaul.visual.VisualComponents;
import java.util.Map;
import javax.swing.JComponent;
import net.runelite.api.MenuEntry;
import net.runelite.api.Renderable;

/**
 * What one kind of hunt adds to a round. {@link HuntClient} does everything the kinds share: reading the
 * round, sending finds, misses and state, retries, the round panel and the timer.
 *
 * <p>Only the game of the current round is called, always on the client thread except {@link #panel}.</p>
 */
interface HuntGame {
	/** What a game may send. Each call returns at once. */
	interface Reports {
		/** This player reached the hider with this id. */
		void reportFind(long hiderId);

		/** One wrong guess. The total is sent, so a repeated request never counts twice. */
		void reportMiss();

		/** What this hider chose, checked by the website. The last call wins. */
		void setState(Map<String, Object> state);
	}

	/** The event type on the wire, such as "hide_seek". */
	String type();

	/** The round is new or changed, or null when it is no longer this game's round. */
	void roundChanged(HuntRound round);

	/** The round is over for this client: logout, another character, or the plugin stops. */
	default void stop() { roundChanged(null); }

	default void clientTick() { }

	default void menuOpened(MenuEntry[] entries) { }

	/** False hides this renderable. Called very often. */
	default boolean draw(Renderable renderable, boolean drawingUi) { return true; }

	/** One short sentence on how to play this role, for the popup and the panel. */
	default String tip(boolean hider) { return ""; }

	/** What this player looks like in this round, or null for the picture of the event. */
	default javax.swing.Icon picture(HuntRound round) { return null; }

	/** Something on this computer that spoils the round, and how to fix it, or "". Asked once per game tick. */
	default String warning(HuntRound round) { return ""; }

	/** Shown in the round panel while this player hides, or null. Built and used on the Swing thread. */
	default JComponent panel(VisualComponents visuals) { return null; }
}
