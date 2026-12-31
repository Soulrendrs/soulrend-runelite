package com.soulrend;

/** Which sounds play. {@link BannerSoundService.BingoCue#small()} says which ones are not a big moment. */
public enum SoundLevel {
	EVERYTHING("Everything"), BIG_MOMENTS("Big moments"), OFF("Off");

	private final String label;

	SoundLevel(String label) { this.label = label; }

	@Override public String toString() { return label; }
}
