package com.soulrend;

/** Whose tiles give a popup. News about the board as a whole belongs to the team. */
public enum TilePopups {
	EVERYONE("My whole team"), MINE("Only mine"), TEAMMATES("Only teammates"), OFF("Off");

	private final String label;

	TilePopups(String label) { this.label = label; }

	@Override public String toString() { return label; }

	boolean mine() { return this == EVERYONE || this == MINE; }
	boolean team() { return this == EVERYONE || this == TEAMMATES; }

	static TilePopups of(boolean mine, boolean team) {
		return mine ? team ? EVERYONE : MINE : team ? TEAMMATES : OFF;
	}
}
