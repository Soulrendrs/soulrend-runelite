package com.soulrend.overhaul.budget;

import java.util.List;

public final class BudgetBatchLedgerChecks {
    private static int assertions;
    private static void check(boolean value) {
        assertions++;
        if (!value) throw new AssertionError("Assertion " + assertions);
    }
    private static void refuses(Runnable action) {
        assertions++;
        try { action.run(); } catch (IllegalStateException expected) { return; }
        throw new AssertionError("Expected rejection " + assertions);
    }
    private static BudgetBatchLedger<Integer> started() {
        BudgetBatchLedger<Integer> ledger = new BudgetBatchLedger<>(7, 42, 3);
        ledger.add(7, 0, 100);
        return ledger;
    }
    public static void main(String[] args) { run(); }
    public static void run() {
        assertions = 0;
        BudgetBatchLedger<Integer> ledger = started();
        check(!ledger.canSeal());
        List<Integer> first = ledger.take(7, false);
        check(first.equals(List.of(100)));
        check(ledger.buffered() == 1);
        check(ledger.take(7, true).isEmpty());
        ledger.add(7, 1, 200);
        check(ledger.retryLostResponse(7) == first);
        check(ledger.buffered() == 2);
        ledger.acknowledge(7, 42, 3, 1, "capturing");
        check(ledger.acknowledged() == 1);
        check(ledger.buffered() == 1);
        check(ledger.take(7, false).isEmpty());
        for (int i = 2; i < 13; i++) ledger.add(7, i, 100 + i);
        check(ledger.take(7, false).size() == 10);
        check(ledger.buffered() == 12);
        ledger.acknowledge(7, 42, 3, 11, "capturing");
        check(!ledger.canSeal());
        check(ledger.take(7, true).size() == 2);
        ledger.acknowledge(7, 42, 3, 13, "capturing");
        check(ledger.canSeal());
        check(ledger.buffered() == 0);
        for (int scenario = 0; scenario < 4; scenario++) {
            BudgetBatchLedger<Integer> mismatch = started();
            mismatch.take(7, false);
            final int id = scenario == 0 ? 99 : 42;
            final int number = scenario == 1 ? 99 : 3;
            final int next = scenario == 2 ? 2 : 1;
            final String state = scenario == 3 ? "sealed" : "capturing";
            refuses(() -> mismatch.acknowledge(7, id, number, next, state));
            check(mismatch.invalid());
            check(mismatch.buffered() == 0);
            check(!mismatch.canSeal());
        }
        BudgetBatchLedger<Integer> capacity = started();
        capacity.take(7, false);
        for (int i = 1; i < 30; i++) capacity.add(7, i, i);
        check(capacity.buffered() == 30);
        refuses(() -> capacity.add(7, 30, 30));
        check(capacity.invalid());
        BudgetBatchLedger<Integer> changed = started();
        changed.take(7, false);
        refuses(() -> changed.retryLostResponse(8));
        check(changed.invalid());
        check(changed.buffered() == 0);
        BudgetBatchLedger<Integer> exhausted = started();
        exhausted.take(7, false);
        exhausted.retryLostResponse(7);
        refuses(() -> exhausted.retryLostResponse(7));
        check(exhausted.invalid());
        BudgetBatchLedger<Integer> gap = started();
        refuses(() -> gap.add(7, 2, 20));
        check(gap.invalid());
        BudgetBatchLedger<Integer> duplicate = started();
        refuses(() -> duplicate.add(7, 0, 20));
        check(duplicate.invalid());
        BudgetBatchLedger<Integer> stale = started();
        stale.take(7, false);
        stale.invalidate();
        refuses(() -> stale.acknowledge(7, 42, 3, 1, "capturing"));
        check(!stale.canSeal());
        System.out.println("Budget batch ledger: " + assertions + " assertions passed");
    }
}
