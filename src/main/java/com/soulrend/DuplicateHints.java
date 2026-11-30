package com.soulrend;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.HashSet;

/** Local context for manual-review hints only. Never creates an item observation or credit.
 * Conservative subset of exact names; new/ambiguous sources intentionally fall back to manual identification.
 * Champion scroll source names adapted from Anvil's BSD-2-Clause DuplicateInference.
 */
final class DuplicateHints {
    private static final int WINDOW = 3, MAX_CONTEXT = 16;
    private static final Map<String, String> PET_NPC = Map.ofEntries(
        Map.entry("vorkath", "Vorki"), Map.entry("zulrah", "Pet snakeling"),
        Map.entry("giant mole", "Baby mole"), Map.entry("kalphite queen", "Kalphite princess"),
        Map.entry("cerberus", "Hellpuppy"), Map.entry("abyssal sire", "Abyssal orphan"),
        Map.entry("kraken", "Pet kraken"), Map.entry("thermonuclear smoke devil", "Pet smoke devil"),
        Map.entry("dagannoth prime", "Pet dagannoth prime"), Map.entry("dagannoth rex", "Pet dagannoth rex"),
        Map.entry("dagannoth supreme", "Pet dagannoth supreme"), Map.entry("general graardor", "Pet general graardor"),
        Map.entry("kree'arra", "Pet kree'arra"), Map.entry("k'ril tsutsaroth", "Pet k'ril tsutsaroth"),
        Map.entry("commander zilyana", "Pet zilyana"), Map.entry("chaos elemental", "Pet chaos elemental"),
        Map.entry("scorpia", "Scorpia's offspring"));
    private static final Map<String, String> PET_SKILL = Map.of(
        "fishing", "Heron", "mining", "Rock golem", "woodcutting", "Beaver",
        "farming", "Tangleroot", "agility", "Giant squirrel", "thieving", "Rocky",
        "runecraft", "Rift guardian", "runecrafting", "Rift guardian");
    private static final Set<String> SCROLL_NPC = Set.of("hobgoblin", "goblin", "imp", "skeleton",
        "zombie", "ghoul", "earth warrior", "jogre", "lesser demon", "hill giant", "moss giant",
        "fire giant", "ice giant");
    private static final class Context {
        final int tick; final boolean skill; final String name;
        Context(int tick, boolean skill, String name) { this.tick = tick; this.skill = skill; this.name = name; }
    }
    private final ArrayList<Context> contexts = new ArrayList<>();
    private String character, tokenFingerprint;

    private boolean identity(String rsn, String token) {
        if (rsn == null || rsn.isBlank() || token == null || token.isBlank()) return false;
        String fingerprint = DiskFiles.fingerprint(token);
        if (!Rsn.same(character, rsn) || !Objects.equals(tokenFingerprint, fingerprint)) {
            clear(); character = rsn; tokenFingerprint = fingerprint;
        }
        return true;
    }
    private void remember(String rsn, String token, int tick, String source, boolean skill) {
        if (!identity(rsn, token) || source == null || source.isBlank() || tick < 0) return;
        contexts.removeIf(c -> tick < c.tick || tick - c.tick > WINDOW);
        if (contexts.size() >= MAX_CONTEXT) contexts.remove(0);
        contexts.add(new Context(tick, skill, source.strip().toLowerCase(Locale.ROOT)));
    }
    void npc(String rsn, String token, int tick, String source) { remember(rsn, token, tick, source, false); }
    void skill(String rsn, String token, int tick, String source) {
        if (source != null && PET_SKILL.containsKey(source.strip().toLowerCase(Locale.ROOT)))
            remember(rsn, token, tick, source, true);
    }
    String infer(String rsn, String token, int tick, boolean pet) {
        if (!identity(rsn, token)) return null;
        Set<String> candidates = new HashSet<>();
        for (Context c : contexts) {
            if (tick < c.tick || tick - c.tick > WINDOW || !pet && c.skill) continue;
            String candidate = pet ? (c.skill ? PET_SKILL.get(c.name) : PET_NPC.get(c.name))
                : SCROLL_NPC.contains(c.name) ? (c.name.endsWith(" giant") ? "Giant" : c.name) + " Champion's scroll" : null;
            // Do not guess if another recent NPC source is not recognized.
            if (candidate == null && !c.skill) return null;
            if (candidate != null) candidates.add(candidate);
        }
        return candidates.size() == 1 ? candidates.iterator().next() : null;
    }
    void clear() { contexts.clear(); character = tokenFingerprint = null; }
}
