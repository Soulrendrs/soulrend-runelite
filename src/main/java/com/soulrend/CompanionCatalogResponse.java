package com.soulrend;

import com.google.gson.*;
import com.soulrend.overhaul.EventDescriptor;
import com.soulrend.overhaul.EventKey;
import java.util.*;

/** Strict, bounded projection of the staging companion v1 response. Never grants capture or ranking. */
final class CompanionCatalogResponse {
    enum State { READY, UNLINKED, INCOMPATIBLE, MALFORMED, OFFLINE, EXPIRED, PAUSED, RATE_LIMITED }
    static final class Attempt {
        final long number;
        final String status, verification;
        final Long started, ended;
        /** The player's own recorded cost; null when unknown or not scored. */
        final Long gp;
        Attempt(long number, String status, String verification, Long started, Long ended, Long gp) {
            this.gp = gp;
            this.number = number; this.status = status; this.verification = verification;
            this.started = started; this.ended = ended;
        }
    }
    enum GameplayState {
        UNKNOWN("Recording unavailable", "The server did not say whether you can play yet. Check the event on the website."),
        EVENT_ENDED("Event closed", "This event is no longer accepting attempts."),
        DIFFERENT_CHARACTER("Different registered character", "Sign in with the RuneScape character registered on the website."),
        PARTICIPATION_SUSPENDED("Participation unavailable", "Contact event staff to review your participation."),
        REGISTRATION_PENDING("Awaiting approval", "Staff must approve your registration."),
        REGISTRATION_REJECTED("Registration declined", "Contact event staff if your registration needs review."),
        AWAITING_KICKOFF("Registration confirmed", "The event will start automatically at its scheduled time."),
        KICKOFF_DELAYED("Kickoff delayed", "The server is waiting for readiness checks. It will retry automatically."),
        ROSTER_MISSING("Roster unavailable", "Your registration is accepted, but this character has no initialized gameplay roster. Contact event staff."),
        CAPTURE_DISABLED("Recording unavailable", "You're on the roster, but recording is switched off on the server right now."),
        /** Offers the start button only. The server still authorizes every attempt itself. */
        RECORDING_READY("Ready to play", "Start an attempt before you head to the boss. It ends by itself when the boss dies."),
        ATTEMPTS_FINISHED("Attempts finished", "Your attempts or your time are used up. Check the event page for the standings."),
        REGISTRATION_REQUIRED("Registration required", "Register on the event website before kickoff."),
        REGISTRATION_CLOSED("Registration closed", "This character has no accepted registration.");

        final String title, message;
        GameplayState(String title, String message) { this.title = title; this.message = message; }
        static GameplayState fromWire(String value) {
            if (value == null) return UNKNOWN;
            try { return valueOf(value.toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException ex) { return UNKNOWN; }
        }
    }

    static final class BudgetDetail {
        final String boss;
        final GameplayState gameplay;
        final long challengeMinutes;
        final Long maxAttempts, used, deadline;
        final String prize, buyIn;
        final List<Attempt> attempts;
        BudgetDetail(String boss, long challengeMinutes, Long maxAttempts, Long used, Long deadline, List<Attempt> attempts, GameplayState gameplay, String prize, String buyIn) {
            this.prize = prize; this.buyIn = buyIn;
            this.gameplay = gameplay;
            this.boss = boss; this.challengeMinutes = challengeMinutes; this.maxAttempts = maxAttempts;
            this.used = used; this.deadline = deadline; this.attempts = List.copyOf(attempts);
        }
    }
    static final class Detail {
        final String registrationChannel, buyIn;
        final boolean outsideClan, websiteRegistrationOpen;
        final BudgetDetail budget;
        Detail(String channel, String buyIn, boolean outsideClan, boolean websiteRegistrationOpen, BudgetDetail budget) {
            this.registrationChannel = channel;
            this.buyIn = buyIn; this.outsideClan = outsideClan;
            this.websiteRegistrationOpen = websiteRegistrationOpen; this.budget = budget;
        }
        boolean allowsWebsiteRegistration(EventDescriptor event) {
            // Website registration can select another linked character; this is navigation, not enrollment authority.
            return websiteRegistrationOpen && "website".equals(registrationChannel)
                && event.allows(EventDescriptor.Capability.VIEW_DETAILS)
                && event.registration() == EventDescriptor.Registration.OPEN
                && (event.phase() == EventDescriptor.Phase.UPCOMING || event.phase() == EventDescriptor.Phase.ACTIVE);
        }
    }
    /** Snapshot rows have no stable server occurrence ID. Never use them for alerts/replay. */
    static final class ProofActivity {
        final EventKey key;
        final String status;
        final long epoch;
        ProofActivity(EventKey key, String status, long epoch) {
            this.key = key; this.status = status; this.epoch = epoch;
        }
    }
    final State state;
    final List<EventDescriptor> events;
    final Map<EventKey, Detail> details;
    final String username;
    final boolean truncated;
    final List<ProofActivity> activity;
    private CompanionCatalogResponse(State state, List<EventDescriptor> events, Map<EventKey, Detail> details,
                                     String username, boolean truncated, List<ProofActivity> activity) {
        this.state = state; this.events = List.copyOf(events); this.details = Map.copyOf(details);
        this.username = username; this.truncated = truncated; this.activity = List.copyOf(activity);
    }
    static CompanionCatalogResponse failure(State state) {
        return new CompanionCatalogResponse(state, List.of(), Map.of(), null, false, List.of());
    }
    static CompanionCatalogResponse parse(int status, String body) {
        if (status == 401 || status == 403) return failure(State.EXPIRED);
        if (status == 429) return failure(State.RATE_LIMITED);
        if (status != 200) return failure(State.OFFLINE);
        try {
            JsonObject root = new JsonParser().parse(body).getAsJsonObject();
            if (!root.has("companion_schema")) return failure(State.INCOMPATIBLE);
            long schema = integer(root.get("companion_schema"));
            if (schema != 1) return failure(State.INCOMPATIBLE);
            String state = string(root.get("companion_state"), 40);
            boolean truncated = bool(root.get("companion_truncated"));
            JsonArray rows = root.getAsJsonArray("companion_events");
            if (rows == null || rows.size() > 200) throw new IllegalArgumentException();
            if ("character_not_linked".equals(state)) {
                if (rows.size() != 0 || truncated) throw new IllegalArgumentException();
                return failure(State.UNLINKED);
            }
            if (!"available".equals(state) && !"no_available_events".equals(state)) throw new IllegalArgumentException();
            if (("available".equals(state)) != (rows.size() > 0) || (rows.size() == 0 && truncated))
                throw new IllegalArgumentException();
            List<EventDescriptor> events = new ArrayList<>();
            Map<EventKey, Detail> details = new LinkedHashMap<>();
            for (JsonElement element : rows) {
                JsonObject row = element.getAsJsonObject();
                EventKey key = eventKey(row);
                String name = string(row.get("name"), 300);
                if (name.isBlank() || details.containsKey(key)) throw new IllegalArgumentException();
                EventDescriptor.Phase phase = enumValue(EventDescriptor.Phase.class, row.get("phase"), EventDescriptor.Phase.UNKNOWN);
                EventDescriptor.Registration registration = enumValue(EventDescriptor.Registration.class, row.get("registration"), EventDescriptor.Registration.UNKNOWN);
                EventDescriptor.Eligibility eligibility = enumValue(EventDescriptor.Eligibility.class, row.get("eligibility"), EventDescriptor.Eligibility.UNKNOWN);
                String channel = optionalString(row.get("registration_channel"), 30);
                JsonObject requirements = row.getAsJsonObject("requirements");
                if (requirements == null) throw new IllegalArgumentException();
                String buyIn = null;
                boolean outside = false;
                Set<EventDescriptor.Capability> caps = EnumSet.noneOf(EventDescriptor.Capability.class);
                JsonArray offered = row.getAsJsonArray("capabilities");
                if (offered == null || offered.size() > 32) throw new IllegalArgumentException();
                Set<String> grants = new HashSet<>();
                for (JsonElement grant : offered) grants.add(string(grant, 64));
                if (key.knownType() && grants.contains("view_details")) caps.add(EventDescriptor.Capability.VIEW_DETAILS);
                if (EventKey.CLASSIC_BINGO.equals(key.type()) && key.id() <= Integer.MAX_VALUE) {
                    if (grants.contains("view_board")) caps.add(EventDescriptor.Capability.VIEW_BOARD);
                    if ("legacy".equals(channel) && grants.contains("request_registration")
                            && bool(row.get("registration_open"))
                            && !bool(requirements.get("rules_acknowledgement_required"))) {
                        buyIn = string(requirements.get("buy_in_amount"), 100);
                        outside = bool(requirements.get("allow_outside_clan"));
                        caps.add(EventDescriptor.Capability.REQUEST_REGISTRATION);
                    }
                }
                String description = string(row.get("description"), 2000);
                Long startsAt = epoch(row.get("start_at_epoch"));
                Long endsAt = epoch(row.get("end_at_epoch"));
                boolean showDetails = grants.contains("view_details") && phase != EventDescriptor.Phase.UNKNOWN;
                events.add(new EventDescriptor(key, name, phase, registration, eligibility, caps,
                    showDetails ? description : "", showDetails ? startsAt : null, showDetails ? endsAt : null));
                BudgetDetail budget = EventKey.LOWER_THE_BETTER.equals(key.type())
                    ? budgetDetail(row, requirements, registration, eligibility) : null;
                // The Activity tab also reads budget details. Never retain attempt history or
                // challenge details for rows without a current detail grant, including unknown phases.
                boolean websiteRegistrationOpen = showDetails && key.knownType() && "website".equals(channel)
                    && row.has("registration_open") && bool(row.get("registration_open"));
                details.put(key, new Detail(channel, buyIn, outside, websiteRegistrationOpen,
                    showDetails ? budget : null));
            }
            String username = optionalString(root.get("username"), 300);
            List<ProofActivity> activity = new ArrayList<>();
            JsonArray proofs = root.getAsJsonArray("companion_activity");
            if (proofs == null || proofs.size() > 20) throw new IllegalArgumentException();
            for (JsonElement element : proofs) {
                JsonObject proof = element.getAsJsonObject();
                EventKey key = eventKey(proof);
                String kind = string(proof.get("kind"), 40), outcome = string(proof.get("status"), 40);
                Long at = epoch(proof.get("at_epoch"));
                if (at != null && EventKey.CLASSIC_BINGO.equals(key.type())
                        && "evidence_result".equals(kind) && Set.of("pending", "approved", "rejected").contains(outcome)
                        && events.stream().anyMatch(event -> event.key().equals(key)
                            && event.allows(EventDescriptor.Capability.VIEW_BOARD))) {
                    activity.add(new ProofActivity(key, outcome, at));
                }
            }
            return new CompanionCatalogResponse(State.READY, events, details, username, truncated, activity);
        } catch (RuntimeException invalid) {
            return failure(State.MALFORMED);
        }
    }
    private static BudgetDetail budgetDetail(JsonObject row, JsonObject requirements,
            EventDescriptor.Registration registration, EventDescriptor.Eligibility eligibility) {
        if (!bool(requirements.get("runelite_required")) || bool(row.get("ranking_enabled")))
            throw new IllegalArgumentException("Unsupported competition contract");
        String boss = optionalString(requirements.get("boss_key"), 64);
        long minutes = integer(requirements.get("challenge_minutes"));
        if (minutes == 0) throw new IllegalArgumentException();
        Long max = optionalInteger(requirements.get("max_attempts"));
        if (max != null && max == 0) throw new IllegalArgumentException();
        Long used = null, deadline = null;
        List<Attempt> attempts = new ArrayList<>();
        if (registration == EventDescriptor.Registration.ACCEPTED
                && eligibility == EventDescriptor.Eligibility.ELIGIBLE && row.has("progress")) {
            JsonObject progress = row.getAsJsonObject("progress");
            used = integer(progress.get("attempts_used"));
            Long limit = optionalInteger(progress.get("max_attempts"));
            if (!Objects.equals(max, limit)) throw new IllegalArgumentException();
            deadline = epoch(progress.get("deadline_at_epoch"));
            JsonArray history = progress.getAsJsonArray("recent_attempts");
            if (history == null || history.size() > 5 || history.size() > used) throw new IllegalArgumentException();
            Set<Long> numbers = new HashSet<>();
            for (JsonElement element : history) {
                JsonObject a = element.getAsJsonObject();
                long n = integer(a.get("number"));
                String status = string(a.get("status"), 20), verification = string(a.get("verification"), 20);
                if (n == 0 || !numbers.add(n) || !Set.of("capturing", "sealed", "invalid").contains(status)
                        || !Set.of("none", "pending", "verified", "rejected").contains(verification))
                    throw new IllegalArgumentException();
                Long start = epoch(a.get("started_at_epoch")), end = epoch(a.get("ended_at_epoch"));
                if (start == null || end != null && end < start) throw new IllegalArgumentException();
                if (!"sealed".equals(status) && !"none".equals(verification))
                    throw new IllegalArgumentException();
                attempts.add(new Attempt(n, status, verification, start, end, optionalInteger(a.get("scored_gp"))));
            }
        }
        // This additive field is explanatory only. A malformed future diagnostic
        // must not take down otherwise valid Classic and competition catalog rows.
        GameplayState gameplay = GameplayState.UNKNOWN;
        try {
            gameplay = GameplayState.fromWire(optionalString(requirements.get("gameplay_state"), 40));
        } catch (IllegalArgumentException ignored) {
            // Unknown status never grants recording, registration or ranking.
        }
        return new BudgetDetail(boss, minutes, max, used, deadline, attempts, gameplay,
            optionalString(requirements.get("prize"), 100), optionalString(requirements.get("buy_in_amount"), 100));
    }
    private static EventKey eventKey(JsonObject row) {
        // Explicit null, numbers, whitespace, mismatched type/id and noncanonical
        // numeric spellings fail closed. Only an absent field is legacy v1.
        String canonical = row.has("event_key") ? string(row.get("event_key"), 80) : null;
        return EventKey.fromWire(string(row.get("type"), 64), integer(row.get("id")), canonical);
    }

    private static Long optionalInteger(JsonElement value) {
        return value == null || value.isJsonNull() ? null : integer(value);
    }
    private static String string(JsonElement value, int max) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException();
        String text = value.getAsString();
        if (text.codePointCount(0, text.length()) > max) throw new IllegalArgumentException();
        return text;
    }
    private static String optionalString(JsonElement value, int max) {
        return value == null || value.isJsonNull() ? null : string(value, max);
    }
    private static boolean bool(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean())
            throw new IllegalArgumentException();
        return value.getAsBoolean();
    }
    private static long integer(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException();
        String raw = value.getAsString();
        if (!raw.matches("[0-9]{1,19}")) throw new IllegalArgumentException();
        return Long.parseLong(raw);
    }
    private static Long epoch(JsonElement value) {
        if (value == null || value.isJsonNull()) return null;
        long seconds = integer(value);
        if (seconds > 253402300799L) throw new IllegalArgumentException();
        return seconds;
    }
    private static <T extends Enum<T>> T enumValue(Class<T> type, JsonElement value, T fallback) {
        String raw = string(value, 40);
        try { return Enum.valueOf(type, raw.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException unknown) { return fallback; }
    }
}
