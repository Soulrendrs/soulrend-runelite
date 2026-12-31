package com.soulrend;

/** One choice over all popups and sounds. The separate settings keep their meaning within it. */
public enum PopupMood {
	CALM("Calm"), NORMAL("Normal"), PARTY("Party");

	private final String label;

	PopupMood(String label) { this.label = label; }

	@Override public String toString() { return label; }

	static boolean calm(SoulrendConfig config) { return config.popupMood() == CALM; }
	static boolean party(SoulrendConfig config) { return config.popupMood() == PARTY; }
	static boolean animates(SoulrendConfig config) { return config.popupEffects() != PopupEffects.NONE && !calm(config); }
}
