package com.soulrend;

import java.util.function.BooleanSupplier;

/**
 * Whether the player is fighting, so popups can wait. It only knows that a hit landed on or by the player.
 * "Over" means ten quiet seconds, long enough that it never tells anything about a boss's phases.
 */
final class FightQuiet {
	static final long IDLE_MS = 10_000;
	/** Long training never keeps news back for longer than this. */
	static final long MAX_HOLD_MS = 300_000;

	private final BooleanSupplier enabled;
	private long lastHit = -IDLE_MS, holdingSince = -1;

	FightQuiet(BooleanSupplier enabled) { this.enabled = enabled; }

	void hit(long now) { lastHit = now; }

	void stop() { lastHit = -IDLE_MS; }

	boolean fighting(long now) { return now - lastHit < IDLE_MS; }

	/** Asked once per frame by the popup. */
	boolean hold(long now) {
		if (!enabled.getAsBoolean() || !fighting(now)) {
			holdingSince = -1;
			return false;
		}
		if (holdingSince < 0) holdingSince = now;
		if (now - holdingSince < MAX_HOLD_MS) return true;
		holdingSince = now;
		return false;
	}
}
