package com.soulrend;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.Collection;
import java.util.Set;
import java.util.HashSet;
import net.runelite.api.Client;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;

/**
 * How the boss of an event is fought, as the website describes it (lower_the_better/bosses.py there): which monsters
 * it is made of, where the fight is and what ends it. A new boss needs no new plugin.
 */
final class BossFight {
    private static final int MOST = 64;

    /** The boss itself, which the killcam films. */
    final int[] npcIds;
    /** What else belongs to the fight, such as tentacles. */
    private final Set<Integer> parts;
    /** The name in the game's kill count message, or empty for a monster without one. */
    final String label;
    /** Only the message ends the kill: a phase, one of two bosses or a wave dying does not. */
    final boolean byCount;
    /** What it takes to kill it, 0 when that isn't known, or -1 for RuneLite's own number. */
    final int health;
    /** A place of its own: map regions, or with none any instance. */
    private final Set<Integer> regions;
    private final boolean instance;
    /** One attempt per visit: caves and raids, that are left when they are done. */
    final boolean visit;
    /** The fight itself moves the player far away and back. */
    final boolean moves;
    /** The place hands out supplies that can't be traded. */
    final boolean supplies;
    /** Varbits that are 0 before the first monster died, and that are all set once at the end of a whole run. */
    final Set<Integer> untouched, finished;

    /** One monster whose death is the kill. */
    BossFight(int[] npcIds, String label) {
        if (npcIds == null || npcIds.length == 0 || label == null) throw new IllegalArgumentException("Boss adapter required");
        for (int id : npcIds) if (id <= 0) throw new IllegalArgumentException("Invalid NPC ID");
        this.npcIds = npcIds.clone();
        this.label = label.trim();
        parts = regions = untouched = finished = Set.of();
        byCount = instance = visit = moves = supplies = false;
        health = -1;
    }

    private BossFight(JsonObject json) {
        npcIds = numbers(json, "npc_ids").stream().mapToInt(Integer::intValue).toArray();
        label = json.has("kill_count_label") && !json.get("kill_count_label").isJsonNull() ? json.get("kill_count_label").getAsString().trim() : "";
        parts = numbers(json, "part_ids");
        byCount = flag(json, "by_count");
        health = json.has("health") && !json.get("health").isJsonNull() ? json.get("health").getAsInt() : -1;
        regions = numbers(json, "regions");
        instance = flag(json, "instance");
        visit = flag(json, "visit");
        moves = flag(json, "moves");
        supplies = flag(json, "supplies");
        untouched = numbers(json, "untouched_varbits");
        finished = numbers(json, "finished_varbits");
        // Without the message nothing would ever end the attempt.
        if (npcIds.length == 0 || label.length() > 40 || byCount && label.isEmpty()) throw new IllegalArgumentException("Invalid boss");
    }

    static BossFight read(JsonObject json) throws IOException {
        try { return new BossFight(json); }
        catch (RuntimeException ex) { throw new IOException("Invalid boss adapter", ex); }
    }

    private static boolean flag(JsonObject json, String key) { return json.has(key) && json.get(key).getAsBoolean(); }

    private static Set<Integer> numbers(JsonObject json, String key) {
        Set<Integer> result = new HashSet<>();
        if (!json.has(key)) return result;
        for (var number : json.getAsJsonArray(key)) {
            if (number.getAsInt() <= 0 || result.size() >= MOST) throw new IllegalArgumentException("Invalid " + key);
            result.add(number.getAsInt());
        }
        return result;
    }

    boolean isBoss(int npcId) {
        for (int id : npcIds) if (id == npcId) return true;
        return false;
    }

    /** Whether hitting this monster belongs to the fight, wherever it is. */
    boolean has(int npcId) { return isBoss(npcId) || parts.contains(npcId); }

    /** Every monster in the place belongs to it: the waves of a cave, the rooms of a raid. */
    boolean everything() { return visit && !regions.isEmpty(); }

    boolean hasPlace() { return instance || !regions.isEmpty(); }

    /** Whether the player is in the boss's own place, or null while an area loads. */
    Boolean inside(Client client) {
        Player me = client.getLocalPlayer();
        WorldView view = client.getTopLevelWorldView();
        if (me == null || view == null || me.getLocalLocation() == null) return null;
        if (regions.isEmpty()) return view.isInstance();
        return regions.contains(WorldPoint.fromLocalInstance(client, me.getLocalLocation()).getRegionID());
    }

    /** How many of these are set. */
    static long set(Client client, Collection<Integer> varbits) {
        return varbits.stream().filter(id -> client.getVarbitValue(id) > 0).count();
    }
}
