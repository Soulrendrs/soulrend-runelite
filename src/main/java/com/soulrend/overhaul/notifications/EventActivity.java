package com.soulrend.overhaul.notifications;

import com.soulrend.overhaul.EventKey;
import java.time.Instant;
import java.util.Objects;

/** Presentation-only activity. Adapters, not the UI, establish source authority. */
public final class EventActivity {
    public enum Kind {
        EVENT_SOON, EVENT_STARTED, EVENT_COMPLETED, REGISTRATION_ACCEPTED,
        REGISTRATION_REJECTED, OBJECTIVE_PROGRESS, OBJECTIVE_UNLOCKED,
        OBJECTIVE_COMPLETED, PROOF_SUBMITTED, PROOF_ACCEPTED, PROOF_REJECTED,
        TEAM_MILESTONE, ATTEMPT_RECORDED, RESULT_VERIFIED, PERSONAL_BEST, FINAL_RESULTS
    }
    public enum Status { LOCAL_PENDING, UPLOADED, CONFIRMED, REJECTED, INVALIDATED }

    public final EventKey event;
    public final String eventName, id, subject, message, detail;
    public final Kind kind;
    public final Status status;
    public final Instant timestamp;
    public final int progress; // -1 unknown, otherwise 0..100

    public EventActivity(EventKey event, String eventName, String id, String subject,
                         Kind kind, Status status, Instant timestamp, String message,
                         String detail, int progress) {
        this.event = Objects.requireNonNull(event);
        this.eventName = clean(eventName, 100);
        this.id = identity(id);
        this.subject = identity(subject);
        this.kind = Objects.requireNonNull(kind);
        this.status = Objects.requireNonNull(status);
        this.timestamp = Objects.requireNonNull(timestamp);
        this.message = clean(message, 160);
        this.detail = clean(detail, 240);
        if (progress < -1 || progress > 100) throw new IllegalArgumentException("Invalid progress");
        this.progress = progress;
        if (this.eventName.isEmpty() || this.message.isEmpty())
            throw new IllegalArgumentException("Missing display text");
        if ((status == Status.LOCAL_PENDING || status == Status.UPLOADED)
                && kind != Kind.PROOF_SUBMITTED && kind != Kind.ATTEMPT_RECORDED)
            throw new IllegalArgumentException("Unconfirmed achievement");
        if (status == Status.REJECTED && kind != Kind.PROOF_REJECTED
                && kind != Kind.REGISTRATION_REJECTED && kind != Kind.ATTEMPT_RECORDED)
            throw new IllegalArgumentException("Invalid rejection kind");
        if ((kind == Kind.PROOF_REJECTED || kind == Kind.REGISTRATION_REJECTED)
                && status != Status.REJECTED && status != Status.INVALIDATED)
            throw new IllegalArgumentException("Invalid rejection status");
    }

    private static String identity(String value) {
        if (value == null || value.isBlank() || value.length() > 128
                || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid activity identity");
        return value;
    }

    private static String clean(String value, int limit) {
        if (value == null) return "";
        String plain = value.replaceAll("[\\p{Cc}\\p{Cf}]", " ").trim();
        return plain.substring(0, Math.min(plain.length(), limit));
    }

    public boolean achievement() {
        if (status != Status.CONFIRMED || !event.knownType()) return false;
        switch (kind) {
            case EVENT_COMPLETED: case OBJECTIVE_COMPLETED: case OBJECTIVE_UNLOCKED:
            case TEAM_MILESTONE: case RESULT_VERIFIED: case PERSONAL_BEST: case FINAL_RESULTS:
                return true;
            default: return false;
        }
    }

    public String statusLabel() {
        switch (status) {
            case LOCAL_PENDING: return "Local pending";
            case UPLOADED: return "Awaiting review";
            case CONFIRMED: return "Confirmed";
            case REJECTED: return "Rejected";
            default: return "Didn't count";
        }
    }

    public String displayMessage() {
        switch (status) {
            case LOCAL_PENDING: return kind == Kind.PROOF_SUBMITTED ? "Proof pending upload" : "Attempt pending upload";
            case UPLOADED: return kind == Kind.PROOF_SUBMITTED ? "Proof uploaded" : "Attempt uploaded";
            case REJECTED: return kind == Kind.REGISTRATION_REJECTED ? "Registration rejected"
                    : kind == Kind.PROOF_REJECTED ? "Proof rejected" : "Attempt rejected";
            case INVALIDATED: return kind == Kind.ATTEMPT_RECORDED ? message : "Didn't count";
            default: return message;
        }
    }
}
