package com.soulrend.overhaul;

/** Every event type this client knows. A new type is one line here; other types stay generic and read-only. */
public enum EventType {
	CLASSIC_BINGO("classic_bingo", "Classic Bingo", "/events/"),
	LOWER_THE_BETTER("lower_the_better", "Lower the Better", "/events/lower-the-better/"),
	HIDE_SEEK("hide_seek", "Hide & Seek", "/events/hide-seek/"),
	PROP_HUNT("prop_hunt", "Prop Hunt", "/events/prop-hunt/");

	/** The v1 wire type. */
	public final String wire;
	public final String label;
	private final String path;

	EventType(String wire, String label, String path) {
		this.wire = wire;
		this.label = label;
		this.path = path;
	}

	public static EventType of(String wire) {
		for (EventType type : values()) if (type.wire.equals(wire)) return type;
		return null;
	}

	public String websitePath(long id) {
		return path + id + "/";
	}
}
