package com.soulrend;

import com.google.gson.*;
import com.soulrend.overhaul.EventDescriptor;
import com.soulrend.overhaul.EventKey;
import java.util.*;

/** Strict, bounded projection of the staging companion v1 response. Never grants capture or ranking. */
final class CompanionCatalogResponse {
    enum State { READY, UNLINKED, INCOMPATIBLE, MALFORMED, OFFLINE, EXPIRED, PAUSED, RATE_LIMITED }
    static final class Detail {
        final String description, registrationChannel, buyIn;
        final boolean outsideClan;
        final Long start, end;
        Detail(String description, String channel, String buyIn, boolean outsideClan, Long start, Long end) {
            this.description = description; this.registrationChannel = channel;
            this.buyIn = buyIn; this.outsideClan = outsideClan; this.start = start; this.end = end;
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
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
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
                EventKey key = new EventKey(string(row.get("type"), 64), integer(row.get("id")));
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
                events.add(new EventDescriptor(key, name, phase, registration, eligibility, caps));
                details.put(key, new Detail(string(row.get("description"), 2000), channel, buyIn, outside,
                    epoch(row.get("start_at_epoch")), epoch(row.get("end_at_epoch"))));
            }
            String username = optionalString(root.get("username"), 300);
            List<ProofActivity> activity = new ArrayList<>();
            JsonArray proofs = root.getAsJsonArray("companion_activity");
            if (proofs == null || proofs.size() > 20) throw new IllegalArgumentException();
            for (JsonElement element : proofs) {
                JsonObject proof = element.getAsJsonObject();
                EventKey key = new EventKey(string(proof.get("type"), 64), integer(proof.get("id")));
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
