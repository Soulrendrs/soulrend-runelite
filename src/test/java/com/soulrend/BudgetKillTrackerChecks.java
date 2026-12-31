package com.soulrend;

public final class BudgetKillTrackerChecks {
    private static int assertions;
    private static void check(boolean value) {
        assertions++;
        if (!value) throw new AssertionError("Assertion " + assertions);
    }
    private static BudgetKillTracker tracker() {
        return new BudgetKillTracker(new BossFight(new int[] {100, 101}, "Synthetic boss"));
    }
    private static void chat(BudgetKillTracker t, String count, int tick) {
        t.chat("Your Synthetic boss kill count is: " + count + ".", tick);
    }
    public static void main(String[] args) { run(); }
    public static void run() {
        assertions = 0;
        // The game's message decides, before or after the death; the first one is this kill's.
        for (int delta = -30; delta <= 30; delta++) {
            BudgetKillTracker t = tracker();
            if (delta < 0) chat(t, "1,234", 100 + delta);
            check(t.confirmed() == (delta < 0));
            check(t.npcDied(100, 100));
            if (delta >= 0) chat(t, "1,234", 100 + delta);
            check(t.confirmed() == (delta <= 25));
            check(t.killCount() == (delta <= 25 ? 1234 : 0));
            check(!t.npcDied(101, 102));
        }
        for (String invalid : new String[] {"1,,2", "12,34", "1,2345", ",12", "12,", "0", "-1", "2147483648", "2,147,483,648", "1.5", "00,001"}) {
            BudgetKillTracker t = tracker();
            t.npcDied(100, 100);
            chat(t, invalid, 101);
            check(!t.confirmed());
            check(t.killCount() == 0);
            chat(t, "2,147,483,647", 102);
            check(t.confirmed() && t.killCount() == Integer.MAX_VALUE);
        }
        BudgetKillTracker first = tracker();
        first.npcDied(100, 100);
        chat(first, "3", 101);
        chat(first, "4", 102);
        check(first.killCount() == 3);
        BudgetKillTracker wrong = tracker();
        check(!wrong.npcDied(999, 100));
        check(!wrong.npcDied(100, -1));
        wrong.chat("Your Other boss kill count is: 5.", 100);
        chat(wrong, "4", -1);
        wrong.npcDied(100, 100);
        check(!wrong.confirmed() && wrong.expired(126));
        BudgetKillTracker fixture = new BudgetKillTracker(new BossFight(new int[]{100}, ""));
        check(!fixture.confirmed() && fixture.killCount() == 0);
        check(fixture.npcDied(100, 1));
        check(fixture.confirmed() && fixture.killCount() == 1);
        System.out.println("Budget kill tracker: " + assertions + " assertions passed");
    }
}
