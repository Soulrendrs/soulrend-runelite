package com.soulrend;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BudgetKillTrackerTest {
    private static final int SARACHNIS = 8713;

    @Test
    public void deathAndKillCountWithinWindowConfirm() {
        var tracker = new BudgetKillTracker(new int[] {SARACHNIS}, "Sarachnis");
        assertTrue(tracker.npcDied(SARACHNIS, 100));
        assertFalse(tracker.confirmed());
        tracker.chat("Your Sarachnis kill count is: 1,204.", 101);
        assertTrue(tracker.confirmed());
        assertEquals(1204, tracker.killCount());
        assertEquals(SARACHNIS, tracker.npc());
    }

    @Test
    public void otherNpcsAndOtherBossesNeverConfirm() {
        var tracker = new BudgetKillTracker(new int[] {SARACHNIS}, "Sarachnis");
        assertFalse(tracker.npcDied(1, 100));
        tracker.chat("Your Vorkath kill count is: 5.", 100);
        assertFalse(tracker.died());
        assertFalse(tracker.confirmed());
    }

    @Test
    public void lateKillCountExpires() {
        var tracker = new BudgetKillTracker(new int[] {SARACHNIS}, "Sarachnis");
        tracker.npcDied(SARACHNIS, 100);
        assertFalse(tracker.expired(105));
        assertTrue(tracker.expired(106));
        tracker.chat("Your Sarachnis kill count is: 3.", 120);
        assertFalse(tracker.confirmed());
    }

    @Test(expected = IllegalArgumentException.class)
    public void adapterIsRequired() {
        new BudgetKillTracker(new int[0], "Sarachnis");
    }

    @Test
    public void stagingTestTargetConfirmsOnDeathOnly() {
        var tracker = new BudgetKillTracker(new int[] {2790}, "");
        assertFalse(tracker.npcDied(2792, 10));
        assertTrue(tracker.npcDied(2790, 10));
        assertTrue(tracker.confirmed());
        assertEquals(1, tracker.killCount());
    }
    @Test
    public void staleMalformedAndAmbiguousSignals() {
        BudgetKillTrackerChecks.run();
    }
}
