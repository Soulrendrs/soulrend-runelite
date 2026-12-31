package com.soulrend;

/** How much moves with a popup. */
public enum PopupEffects {
	FIREWORKS("With fireworks"), NO_FIREWORKS("No fireworks"), NONE("None");

	private final String label;

	PopupEffects(String label) { this.label = label; }

	@Override public String toString() { return label; }
}
