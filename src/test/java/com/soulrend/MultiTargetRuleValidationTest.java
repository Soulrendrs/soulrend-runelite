package com.soulrend;

import com.google.gson.Gson;
import com.google.gson.JsonPrimitive;
import org.junit.Test;
import static org.junit.Assert.*;

/** Exact new pool descriptors; legacy scalar rules remain compatible. */
public class MultiTargetRuleValidationTest {
    private final Gson gson = new Gson();

    @Test
    public void caPoolRequiresExplicitStrategyAndScopeAndHonorsRepeatPolicy() {
        var rule = gson.fromJson("{\"kind\":\"ca\",\"scope\":\"team\",\"strategy\":\"all\","
            + "\"ca_targets\":[{\"task_id\":0,\"task_name\":\"First task\",\"allow_repeat\":false},"
            + "{\"task_id\":1,\"task_name\":\"Second task\",\"allow_repeat\":true}]}", ObjectiveRule.class);
        assertEquals(Integer.valueOf(0), rule.matchingTaskId("first task", false));
        assertNull(rule.matchingTaskId("first task", true));
        assertEquals(Integer.valueOf(1), rule.matchingTaskId("second task", true));
        assertEquals("Second task", rule.taskNameFor(1));
        assertNull(rule.matchingTaskId("unrelated", false));
        rule.strategy = new JsonPrimitive("unknown");
        assertNull(rule.matchingTaskId("first task", false));
        rule.strategy = new JsonPrimitive("any");
        rule.scope = new JsonPrimitive(true);
        assertNull(rule.matchingTaskId("first task", false));
        rule.scope = new JsonPrimitive("solo");
        rule.ca_targets[1].allow_repeat = false;
        assertNull(rule.matchingTaskId("second task", true));
        assertEquals(Integer.valueOf(1), rule.matchingTaskId("second task", false));
        rule.ca_targets[1].task_id = 0;
        assertNull(rule.matchingTaskId("first task", false));
    }

    @Test
    public void combatPoolAcceptsOneAutomaticChildOfMixedPoolAndExactConstraints() {
        var rule = gson.fromJson("{\"kind\":\"combat_clear\",\"combat_protocol\":1,\"scope\":\"solo\","
            + "\"strategy\":\"all\",\"target\":1,\"combat_targets\":[{\"activity\":\"vorkath\","
            + "\"difficulty\":\"normal\",\"target\":2,\"max_duration_cs\":6000,"
            + "\"own_deathless\":false,\"min_raid_level\":null}]}", ObjectiveRule.class);
        var valid = new CombatCompletionParser.Completion("vorkath:normal", 6000, 1);
        assertTrue(rule.combatRule());
        assertTrue(rule.matchesCombat(valid));
        assertFalse(rule.matchesCombat(new CombatCompletionParser.Completion("vorkath:normal", 6001, 1)));
        assertFalse(rule.matchesCombat(new CombatCompletionParser.Completion("zulrah:normal", 6000, 1)));
        assertFalse(rule.matchesCombat(new CombatCompletionParser.Completion("vorkath:normal", 0, 1)));
        assertFalse(rule.matchesCombat(new CombatCompletionParser.Completion("vorkath:normal", 1, 0)));
        rule.target = new JsonPrimitive("1");
        assertFalse(rule.combatRule());
        rule.target = new JsonPrimitive(2);
        assertFalse(rule.combatRule());
        rule.target = new JsonPrimitive(1);
        rule.strategy = null;
        assertFalse(rule.matchesCombat(valid));
        rule.strategy = new JsonPrimitive("any");
        rule.scope = new JsonPrimitive("unknown");
        assertFalse(rule.matchesCombat(valid));
        rule.scope = new JsonPrimitive("team");
        rule.combat_targets[0].own_deathless = true;
        assertFalse(rule.matchesCombat(valid));
        rule.combat_targets[0].own_deathless = false;
        rule.combat_targets[0].min_raid_level = 300;
        assertFalse(rule.matchesCombat(valid));
    }

    @Test
    public void activityPoolRejectsMissingOrInvalidScopeWithoutChangingScalarCompatibility() {
        var rule = gson.fromJson("{\"kind\":\"activity\",\"quantity\":1,\"strategy\":\"all\","
            + "\"activity_targets\":[{\"activity\":\"hunter_rumour\",\"quantity\":5},"
            + "{\"activity\":\"guardians_rift_closed\",\"quantity\":2}]}", ObjectiveRule.class);
        rule.activity_epoch = "a".repeat(64);
        var signal = new ActivityObjectiveSignals.Signal("hunter_rumour", 42);
        assertFalse(rule.matchesActivity(signal));
        rule.scope = new JsonPrimitive("team");
        assertTrue(rule.matchesActivity(signal));
        rule.scope = new JsonPrimitive(7);
        assertFalse(rule.matchesActivity(signal));
        rule.activity_targets = null;
        rule.activity = "hunter_rumour";
        assertTrue(rule.matchesActivity(signal));
    }

    @Test
    public void legacySingleCaAndCombatRulesStillMatch() {
        var ca = gson.fromJson("{\"kind\":\"ca\",\"task_id\":0,\"task_name\":\"One task\"}", ObjectiveRule.class);
        assertEquals(Integer.valueOf(0), ca.matchingTaskId("one task", false));
        assertNull(ca.matchingTaskId("one task", true));
        var combat = gson.fromJson("{\"kind\":\"combat_clear\",\"combat_protocol\":1,"
            + "\"activity\":\"vorkath\",\"difficulty\":\"normal\",\"own_deathless\":false}", ObjectiveRule.class);
        assertTrue(combat.matchesCombat(new CombatCompletionParser.Completion("vorkath:normal", 6000, 1)));
    }
}
