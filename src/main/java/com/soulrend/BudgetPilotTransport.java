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
    private final int pilotId;
    private final String token, character, accountHash;

    BudgetPilotTransport(BingoApiClient api, int pilotId) {
        this.api = Objects.requireNonNull(api);
        if (pilotId <= 0) throw new IllegalArgumentException("Invalid pilot ID");
        this.pilotId = pilotId;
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

    JsonObject activate() throws IOException { return request("activate", Map.of()); }
    JsonObject begin() throws IOException { return request("begin", Map.of()); }

    JsonObject append(int attemptId, List<BudgetAttemptCapture.Sample> samples) throws IOException {
        if (attemptId <= 0 || samples == null || samples.isEmpty() || samples.size() > 10)
            throw new IllegalArgumentException("Invalid capture batch");
        List<Map<String, Object>> frames = new ArrayList<>();
        for (BudgetAttemptCapture.Sample sample : samples) {
            frames.add(Map.of("sequence", sample.sequence, "tick", sample.tick, "holdings", sample.holdings));
        }
        return request("append", Map.of("attempt_id", attemptId, "frames", frames));
    }

    JsonObject finish(int attemptId, int finalSequence) throws IOException {
        if (attemptId <= 0 || finalSequence <= 0) throw new IllegalArgumentException("Invalid capture end");
        return request("finish", Map.of("attempt_id", attemptId, "final_sequence", finalSequence));
    }

    JsonObject abort(int attemptId) throws IOException {
        if (attemptId <= 0) throw new IllegalArgumentException("Invalid attempt ID");
        return request("abort", Map.of("attempt_id", attemptId));
    }

    private JsonObject request(String action, Map<String, Object> fields) throws IOException {
        if (!sameIdentity()) throw new IOException("Staging capture identity changed");
        Map<String, Object> payload = new LinkedHashMap<>(fields);
        payload.put("action", action);
        payload.put("character", character);
        var url = BingoApiClient.STAGING_SITE + "/api/runelite/v1/lower-the-better/pilots/" + pilotId + "/capture";
        var request = BingoApiClient.plainRequest(url)
            .header("Authorization", "Bearer " + token)
            .post(RequestBody.create(BingoApiClient.JSON, api.gson.toJson(payload)));
        return api.execute(api.readClient, request, (response, body) -> {
            if (!sameIdentity()) throw new IOException("Staging capture identity changed");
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
    }
}
