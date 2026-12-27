package com.soulrend;

import java.util.*;
import net.runelite.api.WorldType;

/** Which worlds run apart from the main game, so nothing earned there counts as main-game progress. */
final class WorldInfo {
	/**
	 * Worlds that run their own save — a separate character, its own drops and kill counts — so
	 * nothing earned there is the player's main-game progression.
	 */
	static final Set<WorldType> SEPARATE_SAVE = Collections.unmodifiableSet(EnumSet.of(
		WorldType.SEASONAL, WorldType.DEADMAN, WorldType.HARDCORE_MAIN, WorldType.TOURNAMENT_WORLD,
		WorldType.BETA_WORLD, WorldType.FRESH_START_WORLD));

	/** Minigame worlds with a preset loadout or no save: their levels never post. */
	static final Set<WorldType> PRESET = Collections.unmodifiableSet(EnumSet.of(
		WorldType.PVP_ARENA, WorldType.QUEST_SPEEDRUNNING, WorldType.LAST_MAN_STANDING, WorldType.NOSAVE_MODE));

	/** Is this world a separate save (Leagues, Deadman, hardcore, …)? */
	static boolean separateSave(Collection<WorldType> types) {
		return types != null && !Collections.disjoint(types, SEPARATE_SAVE);
	}

	/** May a level-up post here? The main game, or a separate save the site sent level rules for. */
	static boolean levelsPost(Collection<WorldType> types, boolean modeRules) {
		return (types == null || Collections.disjoint(types, PRESET)) && (!separateSave(types) || modeRules);
	}
}
