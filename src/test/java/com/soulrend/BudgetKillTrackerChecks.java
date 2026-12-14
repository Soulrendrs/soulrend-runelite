package com.soulrend;

public final class BudgetKillTrackerChecks {
    private static int assertions;
    private static void check(boolean value) {
        assertions++;
        if (!value) throw new AssertionError("Assertion " + assertions);
    }
    private static BudgetKillTracker tracker() {
        return new BudgetKillTracker(new int[] {100, 101}, "Synthetic boss");
    }
    private static void chat(BudgetKillTracker t, String count, int tick) {
        t.chat("Your Synthetic boss kill count is: " + count + ".", tick);
    }
    public static void main(String[] args) { run(); }
    public static void run() {
        assertions = 0;
        BudgetKillTracker stale = tracker();
        chat(stale, "2", 80);
        check(stale.npcDied(100, 100));
        check(!stale.confirmed());
        chat(stale, "3", 101);
        check(stale.confirmed() && stale.killCount() == 3);
        BudgetKillTracker fresh = tracker();
        chat(fresh, "2", 80);
        chat(fresh, "3", 99);
        check(fresh.npcDied(101, 100));
        check(fresh.confirmed() && fresh.killCount() == 3);
        for (int delta = -7; delta <= 7; delta++) {
            BudgetKillTracker t = tracker();
            if (delta < 0) chat(t, "1,234", 100 + delta);
            check(t.npcDied(100, 100));
            if (delta >= 0) chat(t, "1,234", 100 + delta);
            check(t.confirmed() == (Math.abs(delta) <= 5));
            check(t.killCount() == (Math.abs(delta) <= 5 ? 1234 : 0));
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
        BudgetKillTracker duplicate = tracker();
        chat(duplicate, "3", 98);
        chat(duplicate, "3", 99);
        duplicate.npcDied(100, 100);
        check(duplicate.confirmed() && duplicate.killCount() == 3);
        for (int tick : new int[] {98, 99}) {
            BudgetKillTracker ambiguous = tracker();
            chat(ambiguous, "3", 98);
            chat(ambiguous, "4", tick);
            ambiguous.npcDied(100, 100);
            check(!ambiguous.confirmed() && ambiguous.killCount() == 0);
            chat(ambiguous, "5", 101);
            check(!ambiguous.confirmed() && ambiguous.expired(106));
        }
        BudgetKillTracker wrong = tracker();
        check(!wrong.npcDied(999, 100));
        check(!wrong.npcDied(100, -1));
        wrong.chat("Your Other boss kill count is: 5.", 100);
        chat(wrong, "4", -1);
        wrong.npcDied(100, 100);
        check(!wrong.confirmed() && wrong.expired(106));
        BudgetKillTracker fixture = new BudgetKillTracker(new int[]{100}, "");
        check(!fixture.confirmed() && fixture.killCount() == 0);
        check(fixture.npcDied(100, 1));
        check(fixture.confirmed() && fixture.killCount() == 1);
        System.out.println("Budget kill tracker: " + assertions + " assertions passed");
    }
}
