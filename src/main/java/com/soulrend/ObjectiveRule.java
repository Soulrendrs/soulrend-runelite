package com.soulrend;

import com.google.gson.JsonElement;
import java.util.Map;
import java.util.Set;

/**
 * Version-one server rule selector. No network, client APIs, or scoring decisions.
 * Extend only with reviewed, fixed observation types; server rules are data, not code.
 */
class ObjectiveRule {
    private static final Set<String> LOOT_SOURCES = Set.of("npc", "event", "pickpocket");
    static final Set<String> GATHERING_SKILLS = Set.of("fishing", "mining", "woodcutting", "cooking", "farming", "hunter");

    int tile;
    String kind;
    Integer item_id, quantity, task_id, npc_id;
    int[] npc_ids;
    NpcTarget[] npc_targets;

    static final class NpcTarget {
        Integer npc_id, quantity;
        int[] npc_ids;
        String npc_name;
    }
    String source, task_name, npc_name, objective_name, icon_path, verification_codeword;
    boolean allow_repeat, duplicate_review;
    JsonElement strategy, scope, target, items, item_ids;
    boolean note_aliases; // server-owned capability, absent on older deployments
    Integer combat_protocol, max_duration_cs, min_raid_level;
    String activity, difficulty, activity_epoch;

    private static boolean stringChoice(JsonElement value, Set<String> choices) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
            && choices.contains(value.getAsString());
    }

    private boolean independentPoolHeader() {
        return stringChoice(strategy, Set.of("all", "any")) && stringChoice(scope, Set.of("team", "solo"));
    }

    private boolean unitPoolTarget() {
        return target != null && target.isJsonPrimitive() && target.getAsJsonPrimitive().isNumber()
            && "1".equals(target.getAsString());
    }

    ActivityTarget[] activity_targets;

    static final class ActivityTarget {
        String activity;
        Integer quantity;
    }

    boolean matchesActivity(ActivityObjectiveSignals.Signal signal) {
        if (!"activity".equals(kind) || signal == null || signal.count <= 0
                || quantity == null || quantity <= 0 || !ActivityEvidenceContract.validEpoch(activity_epoch)) return false;
        if (activity_targets == null)
            return activity != null && ActivityObjectiveSignals.IDS.containsKey(activity) && activity.equals(signal.activity);
        if (quantity != 1 || activity_targets.length < 2 || activity_targets.length > ActivityObjectiveSignals.IDS.size()
                || !independentPoolHeader()) return false;
        var seen = new java.util.HashSet<String>();
        for (var target : activity_targets) {
            if (target == null || target.activity == null || !ActivityObjectiveSignals.IDS.containsKey(target.activity)
                    || target.quantity == null || target.quantity <= 0 || !seen.add(target.activity)) return false;
        }
        return seen.contains(signal.activity);
    }
    Boolean own_deathless;

    CombatTarget[] combat_targets;
    static final class CombatTarget {
        String activity, difficulty;
        Integer target, max_duration_cs, min_raid_level;
        Boolean own_deathless;

        boolean valid() {
            return target != null && target > 0 && Boolean.FALSE.equals(own_deathless)
                && min_raid_level == null && CombatEvidenceContract.supported(activity, difficulty)
                && (max_duration_cs == null || max_duration_cs > 0 && max_duration_cs <= 8640000);
        }

        boolean matches(CombatCompletionParser.Completion completion) {
            return activity.equals(completion.activity) && difficulty.equals(completion.difficulty)
                && (max_duration_cs == null || completion.durationCs <= max_duration_cs);
        }
    }

    boolean combatRule() {
        if (!"combat_clear".equals(kind) || !Integer.valueOf(1).equals(combat_protocol)) return false;
        if (combat_targets != null) {
            // The server exposes only automatically supported children. A mixed
            // manual/automatic pool can therefore have exactly one child here.
            if (combat_targets.length < 1 || combat_targets.length > 16
                    || !independentPoolHeader() || !unitPoolTarget()) return false;
            var seen = new java.util.HashSet<String>();
            for (var child : combat_targets)
                if (child == null || !child.valid() || !seen.add(child.activity + ":" + child.difficulty)) return false;
            return true;
        }
        return Boolean.FALSE.equals(own_deathless) && min_raid_level == null
            && CombatEvidenceContract.supported(activity, difficulty)
            && (max_duration_cs == null || max_duration_cs > 0 && max_duration_cs <= 8640000);
    }

    boolean matchesCombat(CombatCompletionParser.Completion completion) {
        if (!combatRule() || completion == null || completion.counter <= 0
                || completion.durationCs <= 0 || completion.durationCs > 8640000) return false;
        if (combat_targets != null) {
            for (var child : combat_targets) if (child.matches(completion)) return true;
            return false;
        }
        return activity.equals(completion.activity) && difficulty.equals(completion.difficulty)
            && (max_duration_cs == null || completion.durationCs <= max_duration_cs);
    }

    boolean isItemBatch() {
        return "item_pool".equals(kind) || "loot_value".equals(kind);
    }

    boolean matchesNpc(int observedNpcId) {
        if (!"npc_kill".equals(kind) || npc_id == null || observedNpcId <= 0) return false;
        if (npc_targets != null) return npcTarget(observedNpcId) != null;
        if (npc_ids != null && npc_ids.length > 0) {
            for (int allowed : npc_ids) if (allowed == observedNpcId) return true;
            return false;
        }
        return npc_id == observedNpcId;
    }

    private NpcTarget npcTarget(int observedNpcId) {
        if (npc_targets == null || npc_targets.length < 2 || npc_targets.length > 16
            || npc_ids == null || npc_ids.length < 2 || npc_ids.length > 128
            || !stringChoice(scope, Set.of("team", "solo"))
            || !stringChoice(strategy, Set.of("sets", "any", "quantity"))
            || quantity == null || quantity <= 0) return null;
        boolean sharedQuantity = "quantity".equals(strategy.getAsString());
        if (!sharedQuantity && quantity != 1) return null;
        var seen = new java.util.HashSet<Integer>();
        NpcTarget match = null;
        for (NpcTarget target : npc_targets) {
            if (target == null || target.npc_id == null || target.npc_id <= 0
                || target.quantity == null || target.quantity <= 0
                || (sharedQuantity && target.quantity != 1)
                || target.npc_name == null || target.npc_name.isBlank() || target.npc_name.length() > 120
                || target.npc_ids == null || target.npc_ids.length == 0 || target.npc_ids.length > 128) return null;
            boolean primary = false;
            for (int id : target.npc_ids) {
                if (id <= 0 || !seen.add(id) || seen.size() > 128) return null;
                if (id == target.npc_id) primary = true;
                if (id == observedNpcId) match = target;
            }
            if (!primary) return null;
        }
        var allowed = new java.util.HashSet<Integer>();
        for (int id : npc_ids) if (id <= 0 || !allowed.add(id)) return null;
        return seen.equals(allowed) && seen.contains(npc_id) ? match : null;
    }

    String npcNameFor(int observedNpcId) {
        if (npc_targets == null) return npc_name;
        var target = npcTarget(observedNpcId);
        return target == null ? null : target.npc_name;
    }

    String npcArtworkFor(int observedNpcId) {
        if (npc_targets == null) return icon_path;
        var target = npcTarget(observedNpcId);
        return target == null ? icon_path : "/runescape-assets/npc-icon/" + target.npc_id + "/";
    }

    boolean matchesDrop(Map<Integer, Integer> items, String actualSource) {
        return "drop".equals(kind) && item_id != null && item_id > 0
            && actualSource != null && LOOT_SOURCES.contains(actualSource)
            && items.getOrDefault(item_id, 0) > 0
            && (source == null || source.isEmpty()
                ? "npc".equals(actualSource) || "event".equals(actualSource)
                : source.equals(actualSource));
    }

    boolean matchesGain(String skill, Map<Integer, Integer> gains) {
        return "gain".equals(kind) && item_id != null && item_id > 0
            && skill != null && GATHERING_SKILLS.contains(skill) && skill.equals(source)
            && gains.getOrDefault(item_id, 0) > 0;
    }

    CaTarget[] ca_targets;
    static final class CaTarget {
        Integer task_id;
        String task_name;
        boolean allow_repeat;
    }

    Integer matchingTaskId(String task, boolean repeat) {
        if (!"ca".equals(kind) || task == null || task.isBlank()) return null;
        if (ca_targets != null) {
            if (ca_targets.length < 2 || ca_targets.length > 16 || !independentPoolHeader()) return null;
            var ids = new java.util.HashSet<Integer>();
            var names = new java.util.HashSet<String>();
            Integer result = null;
            for (var child : ca_targets) {
                if (child == null || child.task_id == null || child.task_id < 0 || child.task_name == null
                        || child.task_name.isBlank() || child.task_name.length() > 120 || !ids.add(child.task_id)
                        || !names.add(child.task_name.strip().toLowerCase(java.util.Locale.ROOT))) return null;
                if (child.task_name.strip().equalsIgnoreCase(task.strip()) && (!repeat || child.allow_repeat))
                    result = child.task_id;
            }
            return result;
        }
        return task_id != null && task_id >= 0 && task_name != null
            && task_name.strip().equalsIgnoreCase(task.strip()) && (!repeat || allow_repeat) ? task_id : null;
    }

    String taskNameFor(int id) {
        if (ca_targets != null)
            for (var child : ca_targets) if (child != null && Integer.valueOf(id).equals(child.task_id)) return child.task_name;
        return task_name;
    }

    boolean matchesTask(String task, boolean repeat) {
        return matchingTaskId(task, repeat) != null;
    }
}
