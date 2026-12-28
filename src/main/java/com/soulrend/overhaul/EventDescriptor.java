package com.soulrend.overhaul;

import java.util.Objects;
import java.util.Set;

/** Immutable presentation snapshot. Capabilities never replace server authorization. */
public final class EventDescriptor {
    public enum Phase { UPCOMING, ACTIVE, COMPLETED, CANCELLED, UNKNOWN }
    public enum Registration { NOT_OPEN, OPEN, PENDING, ACCEPTED, REJECTED, CLOSED, UNKNOWN }
    public enum Eligibility { ELIGIBLE, INELIGIBLE, UNKNOWN }
    public enum Capability {
        VIEW_DETAILS, VIEW_BOARD, EDIT_PLAN, SUBMIT_EVIDENCE, RECORD_ATTEMPT
    }

    private final EventKey key;
    private final String name;
    private final Phase phase;
    private final Registration registration;
    private final Eligibility eligibility;
    private final Set<Capability> capabilities;
    private final String description;
    private final Long startsAt;
    private final Long endsAt;

    public EventDescriptor(EventKey key, String name, Phase phase, Registration registration,
                           Eligibility eligibility, Set<Capability> capabilities) {
        this(key, name, phase, registration, eligibility, capabilities, "", null, null);
    }

    public EventDescriptor(EventKey key, String name, Phase phase, Registration registration,
                           Eligibility eligibility, Set<Capability> capabilities,
                           String description, Long startsAt, Long endsAt) {
        this.key = Objects.requireNonNull(key);
        this.name = Objects.requireNonNull(name);
        this.phase = Objects.requireNonNull(phase);
        this.registration = Objects.requireNonNull(registration);
        this.eligibility = Objects.requireNonNull(eligibility);
        this.capabilities = Set.copyOf(capabilities);
        this.description = Objects.requireNonNull(description);
        this.startsAt = startsAt;
        this.endsAt = endsAt;
    }

    public EventKey key() { return key; }
    public String name() { return name; }
    public Phase phase() { return phase; }
    public Registration registration() { return registration; }
    public Eligibility eligibility() { return eligibility; }
    public String description() { return description; }
    public Long startsAt() { return startsAt; }
    public Long endsAt() { return endsAt; }

    /** The list holds only these events. Players sign up on the website, never in the plugin. */
    public boolean signedUp() { return registration == Registration.PENDING || registration == Registration.ACCEPTED; }

    /** Local presentation gate only. Unknown types/statuses and missing grants fail closed. */
    public boolean allows(Capability capability) {
        if (capability == null || !key.knownType() || phase == Phase.UNKNOWN || !capabilities.contains(capability)) return false;
        if (capability == Capability.VIEW_DETAILS) return true;
        if (eligibility != Eligibility.ELIGIBLE) return false;
        if (capability == Capability.VIEW_BOARD)
            return EventKey.CLASSIC_BINGO.equals(key.type()) && phase != Phase.CANCELLED;
        if (capability == Capability.EDIT_PLAN)
            return EventKey.CLASSIC_BINGO.equals(key.type()) && (phase == Phase.UPCOMING || phase == Phase.ACTIVE);
        if (capability == Capability.SUBMIT_EVIDENCE)
            return EventKey.CLASSIC_BINGO.equals(key.type()) && phase == Phase.ACTIVE;
        return capability == Capability.RECORD_ATTEMPT && EventKey.LOWER_THE_BETTER.equals(key.type()) && phase == Phase.ACTIVE;
    }
}
