package com.soulrend;

/**
 * Whether the player is fighting, so fireworks never start in a fight. It only knows that a hit landed on or by
 * the player. "Over" means ten quiet seconds, long enough that it never tells anything about a boss's phases.
 */
final class FightQuiet {
	static final long IDLE_MS = 10_000;

	private long lastHit = -IDLE_MS;

	void hit(long now) { lastHit = now; }

	void stop() { lastHit = -IDLE_MS; }

	boolean fighting(long now) { return now - lastHit < IDLE_MS; }
}
