package com.soulrend;

/** What happens with a pet or Champion's scroll that the game doesn't name. */
public enum UnclearDrops {
	IGNORE("Do nothing"), KEEP("Save on this PC"), SEND("Send to staff");

	private final String label;

	UnclearDrops(String label) { this.label = label; }

	@Override public String toString() { return label; }

	boolean keeps() { return this != IGNORE; }
	boolean sends() { return this == SEND; }
}
