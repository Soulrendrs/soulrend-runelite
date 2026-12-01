package com.soulrend;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.HashSet;
import net.runelite.api.gameval.ItemID;

/** Contextual guesses only: never a real acquisition observation. */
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
        Map.entry("scorpia", "Scorpia's offspring"), Map.entry("king black dragon", "Prince black dragon"),
        Map.entry("corporeal beast", "Pet dark core"), Map.entry("alchemical hydra", "Ikkle hydra"),
        Map.entry("sarachnis", "Sraracha"), Map.entry("skotizo", "Skotos"),
        Map.entry("callisto", "Callisto cub"), Map.entry("artio", "Callisto cub"),
        Map.entry("venenatis", "Venenatis spiderling"), Map.entry("spindel", "Venenatis spiderling"),
        Map.entry("vet'ion", "Vet'ion jr."), Map.entry("calvar'ion", "Vet'ion jr."),
        Map.entry("grotesque guardians", "Noon"), Map.entry("dusk", "Noon"),
        Map.entry("the nightmare", "Little nightmare"), Map.entry("phosani's nightmare", "Little nightmare"),
        Map.entry("phantom muspah", "Muphin"), Map.entry("nex", "Nexling"),
        Map.entry("vardorvis", "Butch"), Map.entry("duke sucellus", "Baron"),
        Map.entry("the leviathan", "Lil'viathan"), Map.entry("the whisperer", "Wisp"),
        Map.entry("araxxor", "Nid"), Map.entry("zalcano", "Smolcano"),
        Map.entry("tzkal-zuk", "Tzrek-zuk"), Map.entry("tztok-jad", "Tzrek-jad"),
        Map.entry("the gauntlet", "Youngllef"), Map.entry("the corrupted gauntlet", "Youngllef"),
        Map.entry("corrupted gauntlet", "Youngllef"), Map.entry("chambers of xeric", "Olmlet"),
        Map.entry("chambers of xeric: challenge mode", "Olmlet"),
        Map.entry("theatre of blood", "Lil' zik"), Map.entry("theatre of blood: hard mode", "Lil' zik"),
        Map.entry("tombs of amascut", "Tumeken's guardian"), Map.entry("tombs of amascut: expert mode", "Tumeken's guardian"),
        Map.entry("fortis colosseum", "Smol heredit"), Map.entry("herbiboar", "Herbi"));
    private static final Map<String, String> PET_SKILL = Map.of(
        "fishing", "Heron", "mining", "Rock golem", "woodcutting", "Beaver",
        "farming", "Tangleroot", "agility", "Giant squirrel", "thieving", "Rocky",
        "runecraft", "Rift guardian", "runecrafting", "Rift guardian");
    // Exact known NPC names rather than wildcarding arbitrary monsters.
    // Item IDs adapted from Anvil's BSD-2-Clause DuplicateInference.
    private static final Map<String, Integer> SCROLL_NPC = Map.ofEntries(
        Map.entry("hobgoblin", ItemID.CHAMPIONS_CHALLENGE_HOBGOBLIN),
        Map.entry("goblin", ItemID.CHAMPIONS_CHALLENGE_GOBLIN),
        Map.entry("imp", ItemID.CHAMPIONS_CHALLENGE_IMP),
        Map.entry("skeleton", ItemID.CHAMPIONS_CHALLENGE_SKELETON),
        Map.entry("zombie", ItemID.CHAMPIONS_CHALLENGE_ZOMBIE),
        Map.entry("ghoul", ItemID.CHAMPIONS_CHALLENGE_GHOUL),
        Map.entry("earth warrior", ItemID.CHAMPIONS_CHALLENGE_EARTHWARRIOR),
        Map.entry("jogre", ItemID.CHAMPIONS_CHALLENGE_JOGRE),
        Map.entry("lesser demon", ItemID.CHAMPIONS_CHALLENGE_LESSERDEMON),
        Map.entry("hill giant", ItemID.CHAMPIONS_CHALLENGE_GIANT),
        Map.entry("moss giant", ItemID.CHAMPIONS_CHALLENGE_GIANT),
        Map.entry("fire giant", ItemID.CHAMPIONS_CHALLENGE_GIANT),
        Map.entry("ice giant", ItemID.CHAMPIONS_CHALLENGE_GIANT));
    static final class Candidate {
        final String name, source, skill;
        final Integer itemId;
        Candidate(String name, String source, String skill, Integer itemId) {
            this.name = name; this.source = source; this.skill = skill; this.itemId = itemId;
        }
        boolean matches(int id, String itemName) {
            return itemId != null ? itemId == id : itemName != null && name.equalsIgnoreCase(itemName.strip());
        }
        String key() { return (itemId == null ? name.toLowerCase(Locale.ROOT) : itemId.toString()) + ":" + source + ":" + skill; }
    }
    private static final class Context {
        final int tick; final String source, name;
        Context(int tick, String source, String name) { this.tick = tick; this.source = source; this.name = name; }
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
    private void remember(String rsn, String token, int tick, String name, String source) {
        if (!identity(rsn, token) || name == null || name.isBlank() || tick < 0) return;
        contexts.removeIf(c -> tick < c.tick || tick - c.tick > WINDOW);
        if (contexts.size() >= MAX_CONTEXT) contexts.remove(0);
        contexts.add(new Context(tick, source, name.strip().toLowerCase(Locale.ROOT)));
    }
    void npc(String rsn, String token, int tick, String name) { remember(rsn, token, tick, name, "npc"); }
    void event(String rsn, String token, int tick, String name) { remember(rsn, token, tick, name, "event"); }
    void skill(String rsn, String token, int tick, String source) {
        if (source != null && PET_SKILL.containsKey(source.strip().toLowerCase(Locale.ROOT)))
            remember(rsn, token, tick, source, "skill");
    }
    Candidate inferCandidate(String rsn, String token, int signalTick, boolean pet) {
        if (!identity(rsn, token)) return null;
        Candidate found = null;
        for (Context c : contexts) {
            if (c.tick > signalTick + 1 || signalTick - c.tick > WINDOW || !pet && !"npc".equals(c.source)) continue;
            Candidate candidate = null;
            if (pet) {
                String name = ("skill".equals(c.source) ? PET_SKILL : PET_NPC).get(c.name);
                if (name != null) candidate = new Candidate(name, "skill".equals(c.source) ? "event" : c.source,
                    "skill".equals(c.source) ? c.name : null, null);
            } else if (SCROLL_NPC.containsKey(c.name)) {
                candidate = new Candidate((c.name.endsWith(" giant") ? "Giant" : c.name) + " Champion's scroll",
                    "npc", null, SCROLL_NPC.get(c.name));
            }
            // Unrecognized recent NPC or loot event is ambiguity, not evidence.
            if (candidate == null && !"skill".equals(c.source)) return null;
            if (candidate == null) continue;
            if (found != null && !found.key().equals(candidate.key())) return null;
            found = candidate;
        }
        return found;
    }
    String infer(String rsn, String token, int tick, boolean pet) {
        Candidate candidate = inferCandidate(rsn, token, tick, pet);
        return candidate == null ? null : candidate.name;
    }
    void clear() { contexts.clear(); character = tokenFingerprint = null; }
}
