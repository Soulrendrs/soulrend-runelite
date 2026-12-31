package com.soulrend;

import com.google.gson.*;
import com.soulrend.overhaul.EventDescriptor;
import com.soulrend.overhaul.EventKey;
import java.util.*;

/** Strict, bounded projection of the companion v1 response. Never grants capture or ranking. */
final class CompanionCatalogResponse {
    enum State { READY, UNLINKED, INCOMPATIBLE, MALFORMED, OFFLINE, EXPIRED, PAUSED, RATE_LIMITED }
    static final class Attempt {
        final long number;
        final String status, verification;
        final Long started, ended;
        /** The player's own recorded cost; null when unknown or not scored. */
        final Long gp;
        /** Why it ended without a counted kill, in the website's words; empty when there is nothing to say. */
        final String note;
        Attempt(long number, String status, String verification, Long started, Long ended, Long gp, String note) {
            this.gp = gp; this.note = note == null ? "" : note;
            this.number = number; this.status = status; this.verification = verification;
            this.started = started; this.ended = ended;
        }
    }
    enum GameplayState {
        UNKNOWN("Check the website", "The event page shows whether you can play yet."),
        EVENT_ENDED("Event over", "The standings are on the event page."),
        PARTICIPATION_SUSPENDED("Not taking part", "The event staff can tell you more."),
        REGISTRATION_PENDING("Sign-up received", "You can play once staff have accepted it."),
        AWAITING_KICKOFF("You're in", "The event starts by itself at its start time."),
        KICKOFF_DELAYED("Starting soon", "The event is almost ready. It starts by itself."),
        ROSTER_MISSING("Not on the player list", "This character wasn't on the list when the event started. The event staff can help."),
        CAPTURE_DISABLED("Recording is off for now", "The website isn't taking attempts at the moment."),
        /** The website still authorizes every attempt itself. */
        RECORDING_READY("Ready to play", "Just fight the boss. Recording starts with your first hit and stops when it dies."),
        ATTEMPTS_FINISHED("You're done", "Your attempts or your time are used up. The standings are on the event page.");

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
        /** Seconds the player can still play, only running in the game; null before the start and for a shared clock. */
        final Long timeLeft;
        final String prize, buyIn;
        /** The newest, and the best to show: one that is recording now, then the cheapest kills. */
        final List<Attempt> attempts, best;
        BudgetDetail(String boss, long challengeMinutes, Long maxAttempts, Long used, Long deadline, Long timeLeft, List<Attempt> attempts, List<Attempt> best, GameplayState gameplay, String prize, String buyIn) {
            this.timeLeft = timeLeft;
            this.prize = prize; this.buyIn = buyIn;
            this.gameplay = gameplay;
            this.boss = boss; this.challengeMinutes = challengeMinutes; this.maxAttempts = maxAttempts;
            this.used = used; this.deadline = deadline; this.attempts = List.copyOf(attempts);
            this.best = List.copyOf(best);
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
    /** Lower the Better rows only. */
    final Map<EventKey, BudgetDetail> budgets;
    final String username;
    final boolean truncated;
    final List<ProofActivity> activity;
    private CompanionCatalogResponse(State state, List<EventDescriptor> events, Map<EventKey, BudgetDetail> budgets,
                                     String username, boolean truncated, List<ProofActivity> activity) {
        this.state = state; this.events = List.copyOf(events); this.budgets = Map.copyOf(budgets);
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
            Set<EventKey> seen = new HashSet<>();
            Map<EventKey, BudgetDetail> budgets = new LinkedHashMap<>();
            for (JsonElement element : rows) {
                JsonObject row = element.getAsJsonObject();
                EventKey key = eventKey(row);
                String name = string(row.get("name"), 300);
                if (name.isBlank() || !seen.add(key)) throw new IllegalArgumentException();
                EventDescriptor.Phase phase = enumValue(EventDescriptor.Phase.class, row.get("phase"), EventDescriptor.Phase.UNKNOWN);
                EventDescriptor.Registration registration = enumValue(EventDescriptor.Registration.class, row.get("registration"), EventDescriptor.Registration.UNKNOWN);
                EventDescriptor.Eligibility eligibility = enumValue(EventDescriptor.Eligibility.class, row.get("eligibility"), EventDescriptor.Eligibility.UNKNOWN);
                JsonObject requirements = row.getAsJsonObject("requirements");
                if (requirements == null) throw new IllegalArgumentException();
                Set<EventDescriptor.Capability> caps = EnumSet.noneOf(EventDescriptor.Capability.class);
                JsonArray offered = row.getAsJsonArray("capabilities");
                if (offered == null || offered.size() > 32) throw new IllegalArgumentException();
                Set<String> grants = new HashSet<>();
                for (JsonElement grant : offered) grants.add(string(grant, 64));
                if (key.knownType() && grants.contains("view_details")) caps.add(EventDescriptor.Capability.VIEW_DETAILS);
                if (EventKey.CLASSIC_BINGO.equals(key.type()) && key.id() <= Integer.MAX_VALUE
                        && grants.contains("view_board")) caps.add(EventDescriptor.Capability.VIEW_BOARD);
                String description = string(row.get("description"), 2000);
                Long startsAt = epoch(row.get("start_at_epoch"));
                Long endsAt = epoch(row.get("end_at_epoch"));
                boolean showDetails = grants.contains("view_details") && phase != EventDescriptor.Phase.UNKNOWN;
                EventDescriptor event = new EventDescriptor(key, name, phase, registration, eligibility, caps,
                    showDetails ? description : "", showDetails ? startsAt : null, showDetails ? endsAt : null);
                BudgetDetail budget = EventKey.LOWER_THE_BETTER.equals(key.type())
                    ? budgetDetail(row, requirements, registration, eligibility) : null;
                // The website sends only the character's own sign-ups; anything else is not listed either.
                if (!event.signedUp()) continue;
                events.add(event);
                // The Activity tab also reads budget details. Never retain attempt history or
                // challenge details for rows without a current detail grant, including unknown phases.
                if (budget != null && showDetails) budgets.put(key, budget);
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
            return new CompanionCatalogResponse(State.READY, events, budgets, username, truncated, activity);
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
        Long used = null, deadline = null, timeLeft = null;
        List<Attempt> attempts = List.of(), best = List.of();
        if (registration == EventDescriptor.Registration.ACCEPTED
                && eligibility == EventDescriptor.Eligibility.ELIGIBLE && row.has("progress")) {
            JsonObject progress = row.getAsJsonObject("progress");
            used = integer(progress.get("attempts_used"));
            Long limit = optionalInteger(progress.get("max_attempts"));
            if (!Objects.equals(max, limit)) throw new IllegalArgumentException();
            deadline = epoch(progress.get("deadline_at_epoch"));
            timeLeft = optionalInteger(progress.get("time_left_seconds"));
            attempts = attempts(progress.getAsJsonArray("recent_attempts"), used);
            // Older websites only send the newest ones.
            best = progress.has("best_attempts") ? attempts(progress.getAsJsonArray("best_attempts"), used) : attempts;
        }
        // This additive field is explanatory only. A malformed future diagnostic
        // must not take down otherwise valid Classic and competition catalog rows.
        GameplayState gameplay = GameplayState.UNKNOWN;
        try {
            gameplay = GameplayState.fromWire(optionalString(requirements.get("gameplay_state"), 40));
        } catch (IllegalArgumentException ignored) {
            // Unknown status never grants recording, registration or ranking.
        }
        return new BudgetDetail(boss, minutes, max, used, deadline, timeLeft, attempts, best, gameplay,
            optionalString(requirements.get("prize"), 100), optionalString(requirements.get("buy_in_amount"), 100));
    }
    private static List<Attempt> attempts(JsonArray history, long used) {
        if (history == null || history.size() > 5 || history.size() > used) throw new IllegalArgumentException();
        List<Attempt> attempts = new ArrayList<>();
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
            attempts.add(new Attempt(n, status, verification, start, end, optionalInteger(a.get("scored_gp")),
                optionalString(a.get("note"), 200)));
        }
        return attempts;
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
