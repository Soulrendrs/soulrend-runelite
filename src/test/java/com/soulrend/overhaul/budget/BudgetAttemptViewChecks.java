package com.soulrend.overhaul.budget;

import java.util.EnumMap;
import java.util.Map;

import static com.soulrend.overhaul.budget.BudgetAttemptView.Check;
import static com.soulrend.overhaul.budget.BudgetAttemptView.Readiness;
import static com.soulrend.overhaul.budget.BudgetAttemptView.State;

/** Standalone fixture checks also invoked by the repository's JUnit wrapper. */
public final class BudgetAttemptViewChecks {
    private static int assertions;
    private static void check(boolean value) {
        assertions++;
        if (!value) throw new AssertionError("Assertion " + assertions);
    }
    private static void refuses(Runnable action) {
        assertions++;
        try { action.run(); } catch (IllegalArgumentException | IllegalStateException expected) { return; }
        throw new AssertionError("Expected rejection " + assertions);
    }
    public static void main(String[] args) { run(); }
    public static void run() {
        assertions = 0;
        EnumMap<Check, Readiness> all = new EnumMap<>(Check.class);
        for (Check check : Check.values()) all.put(check, Readiness.PASS);
        BudgetAttemptView ready = new BudgetAttemptView(all);
        check(ready.canRequestStart(true));
        check(!ready.canRequestStart(false));
        refuses(() -> ready.requestStart(false));
        for (Check condition : Check.values()) {
            EnumMap<Check, Readiness> incomplete = new EnumMap<>(all);
            incomplete.remove(condition);
            check(!new BudgetAttemptView(incomplete).canRequestStart(true));
            incomplete.put(condition, Readiness.FAIL);
            check(!new BudgetAttemptView(incomplete).canRequestStart(true));
        }
        check(!new BudgetAttemptView(Map.of()).canRequestStart(true));
        all.clear();
        check(ready.canRequestStart(true));
        BudgetAttemptView starting = ready.requestStart(true);
        check(starting.state() == State.STARTING);
        check(!starting.canRequestStart(true));
        refuses(() -> starting.local(State.RECORDING, "fake"));
        refuses(() -> starting.serverResult(State.VERIFIED, 1L, "fake"));
        BudgetAttemptView recording = starting.acknowledgedStart();
        check(recording.state() == State.RECORDING);
        refuses(recording::acknowledgedStart);
        refuses(() -> recording.local(State.VERIFIED, "fake"));
        BudgetAttemptView confirming = recording.local(State.CONFIRMING_KILL, "Local observation");
        check(confirming.serverGp().isEmpty());
        BudgetAttemptView submitting = confirming.local(State.SUBMITTING, "Sending");
        BudgetAttemptView unknown = submitting.local(State.OUTCOME_UNKNOWN, "Lost response");
        check(unknown.serverGp().isEmpty());
        check(!unknown.canRequestStart(true));
        refuses(() -> unknown.serverResult(State.VERIFIED, null, "Missing price"));
        refuses(() -> unknown.serverResult(State.VERIFIED, -1L, "Invalid price"));
        BudgetAttemptView review = unknown.serverResult(State.AWAITING_REVIEW, 250L, "Pending");
        check(review.state() == State.AWAITING_REVIEW);
        check(review.serverGp().orElseThrow() == 250L);
        BudgetAttemptView verified = review.serverResult(State.VERIFIED, 250L, "Confirmed");
        check(verified.state() == State.VERIFIED);
        check(verified.serverGp().orElseThrow() == 250L);
        refuses(() -> verified.serverResult(State.VERIFIED, 1L, "Duplicate"));
        check(review.serverResult(State.REJECTED, null, "Rejected").serverGp().isEmpty());
        check(recording.local(State.INVALIDATED, "Identity changed").serverGp().isEmpty());
        check(submitting.serverResult(State.ABANDONED, null, "No kill").state() == State.ABANDONED);
        System.out.println("Budget attempt view: " + assertions + " assertions passed");
    }
}
