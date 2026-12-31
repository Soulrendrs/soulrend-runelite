package com.soulrend;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import okhttp3.RequestBody;

/**
 * Sends one event's attempts. Blocking calls MUST run off the game/EDT
 * threads. Never queues evidence to disk or retries across a changed identity.
 */
final class BudgetPilotTransport {
    private final BingoApiClient api;
    private final String route;
    private final SignedInIdentity identity;
    private final String token, character;

    BudgetPilotTransport(BingoApiClient api, int pilotId) {
        this(api, captureRoute(pilotId));
    }

    private static String captureRoute(int pilotId) {
        if (pilotId <= 0) throw new IllegalArgumentException("Invalid pilot ID");
        return pilotId + "/capture";
    }

    static BudgetPilotTransport discovery(BingoApiClient api) {
        return new BudgetPilotTransport(api, "discover");
    }

    private BudgetPilotTransport(BingoApiClient api, String route) {
        this.api = Objects.requireNonNull(api);
        this.route = route;
        identity = new SignedInIdentity(api);
        token = identity.token;
        character = identity.character;
        if (!sameIdentity()) throw new IllegalStateException("Sign in on a linked character first");
    }

    boolean sameIdentity() { return identity.current(); }

    private boolean equipmentSplit;
    /** Whether the website takes what else happened: help, prepot and own things picked up. Older ones refuse it. */
    private volatile boolean detailed;
    /** Whether it counts what a rune pouch and Dizana's quiver hold. */
    private volatile boolean inside;

    JsonObject preview() throws IOException {
        JsonObject result = request("preview", Map.of());
        equipmentSplit = result.has("equipment_split") && result.get("equipment_split").getAsBoolean();
        int evidence = result.has("evidence") ? result.get("evidence").getAsInt() : 0;
        detailed = evidence >= 2;
        inside = evidence >= 3;
        return result;
    }

    /** What the website said in its last preview, for a transport that does not ask again yet. */
    void sameWebsite(BudgetPilotTransport before) {
        equipmentSplit = before.equipmentSplit;
        detailed = before.detailed;
        inside = before.inside;
    }

    boolean detailed() { return detailed; }

    boolean countsInside() { return inside; }

    JsonObject activate() throws IOException { return request("activate", Map.of()); }

    /** On a free-to-play world members items cannot be used, so the website counts them as 0 GP. */
    JsonObject begin(boolean freeToPlay) throws IOException { return begin(freeToPlay, List.of(), false); }

    /** @param prepot what was used before the first recorded tick, @param unseenBoost levels were raised by something else */
    JsonObject begin(boolean freeToPlay, List<BudgetSupplies.Use> prepot, boolean unseenBoost) throws IOException {
        Map<String, Object> fields = new LinkedHashMap<>();
        if (freeToPlay) fields.put("free_to_play", true);
        if (detailed && !prepot.isEmpty()) fields.put("prepot", BudgetSupplies.wire(prepot));
        if (detailed && unseenBoost) fields.put("unseen_boost", true);
        return request("begin", fields);
    }

    List<PilotChoice> discover() throws IOException {
        var choices = new ArrayList<PilotChoice>();
        var pilots = request("discover", Map.of()).getAsJsonArray("pilots");
        if (pilots == null || pilots.size() > 50) throw new IOException("Invalid pilot list");
        for (var entry : pilots) {
            var pilot = entry.getAsJsonObject();
            int id = pilot.get("pilot_id").getAsInt();
            String name = pilot.get("name").getAsString();
            String boss = pilot.get("boss").getAsString();
            if (id <= 0 || !Rsn.same(character, pilot.get("character").getAsString())) {
                throw new IOException("Invalid pilot choice");
            }
            int[] npcIds = new int[0];
            String killLabel = null;
            var adapter = pilot.get("boss_adapter");
            if (adapter != null && adapter.isJsonObject()) {
                var ids = adapter.getAsJsonObject().getAsJsonArray("npc_ids");
                if (ids == null || ids.size() == 0 || ids.size() > 16) throw new IOException("Invalid boss adapter");
                npcIds = new int[ids.size()];
                for (int i = 0; i < ids.size(); i++) {
                    npcIds[i] = ids.get(i).getAsInt();
                    if (npcIds[i] <= 0) throw new IOException("Invalid boss adapter");
                }
                var label = adapter.getAsJsonObject().get("kill_count_label");
                // Test targets (e.g. cows) have no kill-count message: an empty label.
                killLabel = label == null || label.isJsonNull() ? "" : label.getAsString();
                if (killLabel.length() > 40) throw new IOException("Invalid boss adapter");
            }
            Long deadline = null;
            if (pilot.has("activated") && pilot.get("activated").getAsBoolean())
                deadline = java.time.OffsetDateTime.parse(pilot.get("deadline").getAsString()).toEpochSecond();
            Integer left = null;
            if (pilot.has("max_attempts") && !pilot.get("max_attempts").isJsonNull())
                left = pilot.get("max_attempts").getAsInt() - pilot.get("attempts_used").getAsInt();
            choices.add(new PilotChoice(id, name, boss, npcIds, killLabel, deadline, left));
        }
        return List.copyOf(choices);
    }

    /** One live event this character can record attempts for. */
    static final class PilotChoice {
        final int id;
        final String event, boss;
        /** Server-owned boss adapter; empty when the boss cannot be verified. */
        final int[] npcIds;
        final String killLabel;
        /** Epoch second at which the player's time is up; null before it started. */
        final Long deadline;
        /** Null without a limit. */
        final Integer attemptsLeft;

        PilotChoice(int id, String event, String boss, int[] npcIds, String killLabel, Long deadline, Integer attemptsLeft) {
            this.id = id;
            this.event = event;
            this.boss = boss;
            this.npcIds = npcIds.clone();
            this.killLabel = killLabel;
            this.deadline = deadline;
            this.attemptsLeft = attemptsLeft;
        }

        boolean playable(long now) {
            return npcIds.length > 0 && killLabel != null && (deadline == null || now < deadline)
                && (attemptsLeft == null || attemptsLeft > 0);
        }

        boolean isBoss(int npcId) {
            for (int id : npcIds) if (id == npcId) return true;
            return false;
        }
    }

    JsonObject append(int attemptId, List<BudgetAttemptCapture.Sample> samples) throws IOException {
        if (attemptId <= 0 || samples == null || samples.isEmpty() || samples.size() > 10)
            throw new IllegalArgumentException("Invalid capture batch");
        List<Map<String, Object>> frames = new ArrayList<>();
        for (BudgetAttemptCapture.Sample sample : samples) {
            Map<String,Object> frame = new LinkedHashMap<>();
            frame.put("sequence", sample.sequence);
            frame.put("tick", sample.tick);
            frame.put("holdings", sample.holdings);
            if (equipmentSplit && sample.sequence == 0) frame.put("worn", sample.worn);
            if (detailed && !sample.own.isEmpty()) frame.put("own", sample.own);
            frames.add(frame);
        }
        return request("append", Map.of("attempt_id", attemptId, "frames", frames));
    }

    /** @param filmed a film of this fight follows if the website wants it, so its page can say so */
    JsonObject kill(int attemptId, int finalSequence, int npcId, int killTick, int killCount, int others, int earlier, boolean filmed) throws IOException {
        if (attemptId <= 0 || finalSequence <= 0 || npcId <= 0 || killTick < 0 || killCount <= 0)
            throw new IllegalArgumentException("Invalid kill evidence");
        Map<String, Object> fields = new LinkedHashMap<>(Map.of("attempt_id", attemptId, "final_sequence", finalSequence,
            "npc_id", npcId, "kill_tick", killTick, "kill_count", killCount));
        if (detailed && others > 0) fields.put("others_damage", others);
        if (detailed && earlier > 0) fields.put("earlier_damage", earlier);
        return request("kill", fields, false, filmed);
    }

    /**
     * Closes an attempt under the identity that opened it. Unlike every other call this is still sent
     * after the local character changes, so the server does not keep an orphaned attempt open (which
     * blocks the next start). It only ever ends capture, and never while the account is paused.
     */
    void abort(int attemptId, String reason) throws IOException { abort(attemptId, reason, 0); }

    /** @param item what ended it, or 0; only for a website that sent a list of refused items */
    void abort(int attemptId, String reason, int item) throws IOException {
        if (attemptId <= 0) throw new IllegalArgumentException("Invalid attempt ID");
        try {
            Map<String, Object> fields = new LinkedHashMap<>(Map.of("attempt_id", attemptId, "reason", reason));
            if (item > 0) fields.put("item", item);
            request("abort", fields, true);
        } catch (Refused answer) {
            // A closed attempt is answered with 409.
            if (answer.code != 409) throw answer;
        }
    }

    /**
     * The player left the game, so their time stops right away. Without this the website notices by itself
     * when it hears nothing for a while. Also sent after the local character is gone.
     */
    void pause() throws IOException { request("pause", Map.of(), true); }

    /** Off the game thread: sends the film of an accepted kill. */
    void replay(int attemptId, KillcamClip clip) throws IOException {
        if (attemptId <= 0) throw new IllegalArgumentException("Invalid attempt ID");
        api.sendKillcam("/api/runelite/v1/lower-the-better/attempts/" + attemptId + "/killcam", token, this::sameIdentity, clip);
    }

    /** Same token and an unpaused account: enough to close what this transport opened. */
    boolean canClose() { return identity.signedIn(); }

    private JsonObject request(String action, Map<String, Object> fields) throws IOException {
        return request(action, fields, false);
    }

    private JsonObject request(String action, Map<String, Object> fields, boolean closing) throws IOException {
        return request(action, fields, closing, false);
    }

    private JsonObject request(String action, Map<String, Object> fields, boolean closing, boolean filmed) throws IOException {
        if (closing ? !canClose() : !sameIdentity()) throw new IOException("Capture identity changed");
        Map<String, Object> payload = new LinkedHashMap<>(fields);
        payload.put("action", action);
        payload.put("character", character);
        var url = BingoApiClient.site() + "/api/runelite/v1/lower-the-better/pilots/" + route + (filmed ? "?filming=1" : "");
        var request = BingoApiClient.plainRequest(url)
            .header("Authorization", "Bearer " + token)
            .post(RequestBody.create(BingoApiClient.JSON, api.gson.toJson(payload)));
        boolean[] answered = {false};
        try {
            return api.execute(api.readClient, request, (response, body) -> {
            answered[0] = true;
            if (closing ? !canClose() : !sameIdentity()) throw new IOException("Capture identity changed");
            if (!response.isSuccessful()) throw new Refused(response.code(), BingoApiClient.jsonObject(body));
            JsonObject result;
            try {
                result = api.gson.fromJson(body, JsonObject.class);
            } catch (JsonParseException e) {
                throw new IOException("Invalid capture response", e);
            }
            if (result == null || !result.has("ranking_enabled")
                    || !result.get("ranking_enabled").isJsonPrimitive()
                    || !result.get("ranking_enabled").getAsJsonPrimitive().isBoolean()
                    || result.get("ranking_enabled").getAsBoolean()) {
                throw new IOException("Unexpected answer from the website");
            }
            return result;
            });
        } catch (IOException e) {
            // No HTTP response at all: the server may or may not have applied the write.
            if (!answered[0] && !(e instanceof LostResponse)) throw new LostResponse(e);
            throw e;
        }
    }

    /** The website answered no. */
    static final class Refused extends IOException {
        final int code;
        /** The website's short name for the reason, or empty. */
        final String error;

        Refused(int code, JsonObject body) {
            this(code, text(body, "error"), text(body, "detail"));
        }

        private Refused(int code, String error, String detail) {
            super("Website refused: HTTP " + code + (error.isEmpty() ? "" : ", " + error) + (detail.isEmpty() ? "" : ", " + detail));
            this.code = code;
            this.error = error;
        }

        private static String text(JsonObject body, String key) {
            var value = body == null ? null : body.get(key);
            if (value == null || !value.isJsonPrimitive()) return "";
            String text = value.getAsString();
            return text.length() > 200 ? text.substring(0, 200) : text;
        }
    }

    /** Whether the same request can work in a moment: no answer, a restarting website or too many requests. */
    static boolean passing(Exception problem) {
        return problem instanceof LostResponse
            || problem instanceof Refused && (((Refused) problem).code >= 500 || ((Refused) problem).code == 429);
    }

    /**
     * The request left but no response arrived. Only this case may be replayed, once, with the
     * identical payload: the server treats an exact replay as idempotent and a changed one as a
     * conflict. A refusal, malformed reply or identity change is never retried.
     */
    static final class LostResponse extends IOException {
        LostResponse(IOException cause) { super("Capture response lost", cause); }
    }
}
