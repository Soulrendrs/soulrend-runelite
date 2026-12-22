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
 * Staging-only, explicit pilot transport. Blocking calls MUST run off the game/EDT
 * threads. Never queues evidence to disk or retries across a changed identity.
 */
final class BudgetPilotTransport {
    private final BingoApiClient api;
    private final String route;
    private final String token, character, accountHash;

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
        token = api.playerToken;
        character = api.getCurrentRsn();
        accountHash = api.getAccountHash();
        if (!sameIdentity()) throw new IllegalStateException("Sign into staging on a linked character first");
    }

    boolean sameIdentity() {
        return BingoApiClient.STAGING_SITE.equals(BingoApiClient.site())
            && BingoApiClient.STAGING_SITE.equals(api.getApiUrl())
            && token != null && !token.isBlank() && token.equals(api.playerToken)
            && character != null && !character.isBlank() && character.length() <= 12
            && Rsn.same(character, api.getCurrentRsn())
            && accountHash != null && !accountHash.isBlank() && accountHash.equals(api.getAccountHash())
            && !api.isAccountPaused();
    }

    private boolean equipmentSplit;

    JsonObject preview() throws IOException {
        JsonObject result = request("preview", Map.of());
        equipmentSplit = result.has("equipment_split") && result.get("equipment_split").getAsBoolean();
        return result;
    }

    JsonObject activate() throws IOException { return request("activate", Map.of()); }
    JsonObject begin() throws IOException { return request("begin", Map.of()); }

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
                // Staging test targets (e.g. cows) have no kill-count message: an empty label.
                killLabel = label == null || label.isJsonNull() ? "" : label.getAsString();
                if (killLabel.length() > 40) throw new IOException("Invalid boss adapter");
            }
            choices.add(new PilotChoice(id, name + " · " + boss, npcIds, killLabel));
        }
        return List.copyOf(choices);
    }

    static final class PilotChoice {
        final int id;
        private final String label;
        /** Server-owned boss adapter; empty when the boss cannot be verified. */
        final int[] npcIds;
        final String killLabel;

        PilotChoice(int id, String label, int[] npcIds, String killLabel) {
            this.id = id;
            this.label = label;
            this.npcIds = npcIds.clone();
            this.killLabel = killLabel;
        }

        boolean verifiable() { return npcIds.length > 0 && killLabel != null; }

        @Override public String toString() { return label; }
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
            frames.add(frame);
        }
        return request("append", Map.of("attempt_id", attemptId, "frames", frames));
    }

    JsonObject finish(int attemptId, int finalSequence) throws IOException {
        if (attemptId <= 0 || finalSequence <= 0) throw new IllegalArgumentException("Invalid capture end");
        return request("finish", Map.of("attempt_id", attemptId, "final_sequence", finalSequence));
    }

    JsonObject kill(int attemptId, int finalSequence, int npcId, int killTick, int killCount) throws IOException {
        if (attemptId <= 0 || finalSequence <= 0 || npcId <= 0 || killTick < 0 || killCount <= 0)
            throw new IllegalArgumentException("Invalid kill evidence");
        return request("kill", Map.of("attempt_id", attemptId, "final_sequence", finalSequence,
            "npc_id", npcId, "kill_tick", killTick, "kill_count", killCount));
    }

    /**
     * Closes an attempt under the identity that opened it. Unlike every other call this is still sent
     * after the local character changes, so the server does not keep an orphaned attempt open (which
     * blocks the next start). It only ever ends capture, and never while the account is paused.
     */
    JsonObject abort(int attemptId) throws IOException {
        if (attemptId <= 0) throw new IllegalArgumentException("Invalid attempt ID");
        return request("abort", Map.of("attempt_id", attemptId), true);
    }

    /** Same token, staging origin and an unpaused account: enough to close what this transport opened. */
    boolean canClose() {
        return BingoApiClient.STAGING_SITE.equals(BingoApiClient.site())
            && token != null && !token.isBlank() && token.equals(api.playerToken) && !api.isAccountPaused();
    }

    private JsonObject request(String action, Map<String, Object> fields) throws IOException {
        return request(action, fields, false);
    }

    private JsonObject request(String action, Map<String, Object> fields, boolean closing) throws IOException {
        if (closing ? !canClose() : !sameIdentity()) throw new IOException("Staging capture identity changed");
        Map<String, Object> payload = new LinkedHashMap<>(fields);
        payload.put("action", action);
        payload.put("character", character);
        var url = BingoApiClient.STAGING_SITE + "/api/runelite/v1/lower-the-better/pilots/" + route;
        var request = BingoApiClient.plainRequest(url)
            .header("Authorization", "Bearer " + token)
            .post(RequestBody.create(BingoApiClient.JSON, api.gson.toJson(payload)));
        boolean[] answered = {false};
        try {
            return api.execute(api.readClient, request, (response, body) -> {
            answered[0] = true;
            if (closing ? !canClose() : !sameIdentity()) throw new IOException("Staging capture identity changed");
            JsonObject result;
            try {
                result = api.gson.fromJson(body, JsonObject.class);
            } catch (JsonParseException e) {
                throw new IOException("Invalid capture response", e);
            }
            if (!response.isSuccessful() || result == null || !result.has("ranking_enabled")
                    || !result.get("ranking_enabled").isJsonPrimitive()
                    || !result.get("ranking_enabled").getAsJsonPrimitive().isBoolean()
                    || result.get("ranking_enabled").getAsBoolean()) {
                throw new IOException("Capture request refused (HTTP " + response.code() + ")");
            }
            return result;
            });
        } catch (IOException e) {
            // No HTTP response at all: the server may or may not have applied the write.
            if (!answered[0] && !(e instanceof LostResponse)) throw new LostResponse(e);
            throw e;
        }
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
