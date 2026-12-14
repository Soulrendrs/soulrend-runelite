package com.soulrend.overhaul.budget;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;

/** Presentation-only preparation and attempt status. No client, transport or capture side effects. */
public final class BudgetAttemptView {
    public enum Check {
        STAGING_ISOLATED, AUTHORIZED_DEVICE, CORRECT_CHARACTER, ACTIVE_EVENT,
        ACCEPTED_REGISTRATION, ELIGIBLE_CHARACTER, ELIGIBLE_WORLD, SUPPORTED_BOSS,
        CONNECTION_AVAILABLE, ATTEMPTS_REMAIN, RESTRICTIONS_MET, CAPTURE_APPROVED
    }
    public enum Readiness { PASS, FAIL, UNKNOWN }
    public enum State {
        READY, STARTING, RECORDING, CONFIRMING_KILL, SUBMITTING, AWAITING_REVIEW,
        VERIFIED, REJECTED, INVALIDATED, ABANDONED, OUTCOME_UNKNOWN
    }
    private final Map<Check, Readiness> checks;
    private final State state;
    private final String reason;
    private final Long serverGp;

    public BudgetAttemptView(Map<Check, Readiness> checks) {
        this(checks, State.READY, "", null);
    }

    private BudgetAttemptView(Map<Check, Readiness> checks, State state, String reason, Long serverGp) {
        EnumMap<Check, Readiness> copy = new EnumMap<>(Check.class);
        for (Check check : Check.values()) {
            Readiness value = checks.get(check);
            copy.put(check, value == null ? Readiness.UNKNOWN : value);
        }
        this.checks = Map.copyOf(copy);
        this.state = state;
        this.reason = reason;
        this.serverGp = serverGp;
    }

    public Map<Check, Readiness> checks() { return checks; }
    public State state() { return state; }
    public String reason() { return reason; }
    public OptionalLong serverGp() { return serverGp == null ? OptionalLong.empty() : OptionalLong.of(serverGp); }

    /** Local readiness is necessary, never sufficient for capture authorization. */
    public boolean canRequestStart(boolean freshConsent) {
        return state == State.READY && freshConsent && checks.values().stream().allMatch(v -> v == Readiness.PASS);
    }

    public BudgetAttemptView requestStart(boolean freshConsent) {
        if (!canRequestStart(freshConsent)) throw new IllegalStateException("Preparation incomplete");
        return next(State.STARTING, "Waiting for server authorization", null);
    }

    /** Local observations cannot produce a reviewed or verified result. */
    public BudgetAttemptView local(State target, String reason) {
        Objects.requireNonNull(target);
        boolean valid;
        switch (state) {
            case STARTING: valid = target == State.INVALIDATED || target == State.OUTCOME_UNKNOWN; break;
            case RECORDING: valid = target == State.CONFIRMING_KILL || target == State.SUBMITTING || target == State.INVALIDATED; break;
            case CONFIRMING_KILL: valid = target == State.SUBMITTING || target == State.INVALIDATED; break;
            case SUBMITTING: valid = target == State.OUTCOME_UNKNOWN || target == State.INVALIDATED; break;
            default: valid = false;
        }
        if (!valid) throw new IllegalStateException("Invalid local transition: " + state + " -> " + target);
        return next(target, Objects.requireNonNull(reason), null);
    }

    /** Called only by the future adapter after identity-scoped, validated server acknowledgement. */
    public BudgetAttemptView acknowledgedStart() {
        if (state != State.STARTING) throw new IllegalStateException("Unexpected start acknowledgement");
        return next(State.RECORDING, "Capture active", null);
    }

    /** No scoring calculation here. Lost responses are unknown until a scoped server receipt arrives. */
    public BudgetAttemptView serverResult(State target, Long gp, String reason) {
        boolean valid = state == State.SUBMITTING || state == State.OUTCOME_UNKNOWN || state == State.AWAITING_REVIEW;
        if (!valid || (target != State.AWAITING_REVIEW && target != State.VERIFIED
                && target != State.REJECTED && target != State.INVALIDATED && target != State.ABANDONED)) {
            throw new IllegalStateException("Unexpected server result");
        }
        if ((gp != null && gp < 0) || (target == State.VERIFIED && gp == null)
                || (gp != null && target != State.VERIFIED && target != State.AWAITING_REVIEW)) {
            throw new IllegalArgumentException("Invalid server valuation");
        }
        return next(target, Objects.requireNonNull(reason), gp);
    }

    private BudgetAttemptView next(State target, String reason, Long gp) {
        return new BudgetAttemptView(checks, target, reason, gp);
    }
}
