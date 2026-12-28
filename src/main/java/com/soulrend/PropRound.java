package com.soulrend;

import java.util.HashMap;
import java.util.Map;

/** What the disguises need to know about the current round. Immutable; the server decides all of it. */
final class PropRound {
	static final PropRound NONE = new PropRound(false, Map.of());

	static final class Disguise {
		final PropCatalog.Prop prop;
		/** Quarter turns, 0 to 3. */
		final int turns;

		Disguise(PropCatalog.Prop prop, int turns) {
			this.prop = prop;
			this.turns = Math.floorMod(turns, 4);
		}

		/** The game measures a full turn as 2048. */
		int orientation() { return turns * 512; }
	}

	/** This player is a seeker and seeking has started. */
	final boolean seeking;
	private final Map<String, Disguise> hiders;

	/** @param hiders disguises of hiders who are not found yet, by character name */
	PropRound(boolean seeking, Map<String, Disguise> hiders) {
		this.seeking = seeking;
		var folded = new HashMap<String, Disguise>();
		hiders.forEach((name, disguise) -> {
			String key = Rsn.normalize(name);
			if (!key.isEmpty() && disguise != null && disguise.prop != null) folded.put(key, disguise);
		});
		this.hiders = Map.copyOf(folded);
	}

	Disguise of(String name) { return hiders.get(Rsn.normalize(name)); }
	boolean empty() { return hiders.isEmpty(); }
}
