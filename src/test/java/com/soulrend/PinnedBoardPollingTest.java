package com.soulrend;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import okhttp3.*;
import org.junit.Test;
import static org.junit.Assert.*;

/** Request counts use the real API client with an in-process HTTP interceptor. */
public class PinnedBoardPollingTest {
    final List<Request> requests = new ArrayList<>();
    int status = 200;
    String body = "{\"tiles\":[{\"id\":1,\"name\":\"One\",\"status\":\"available\"},"
        + "{\"id\":2,\"name\":\"Two\",\"status\":\"available\"},"
        + "{\"id\":3,\"name\":\"Three\",\"status\":\"available\"}]}";
    Runnable duringResponse = () -> {};

    BingoApiClient api() {
        var http = new OkHttpClient.Builder().addInterceptor(chain -> {
            requests.add(chain.request());
            duringResponse.run();
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("test")
                .body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
        }).build();
        var api = new BingoApiClient(new Gson(), http);
        api.configure("test-token");
        api.setCurrentRsn("Player");
        return api;
    }

    TileTracker tracker(BingoApiClient api) {
        var tracker = new TileTracker(null, null, api);
        for (int id = 1; id <= 3; id++) {
            var pin = new TileTracker.Widget(id - 1, id, (tile, site) -> site);
            pin.event = 10;
            tracker.pins.put(id, pin);
        }
        return tracker;
    }

    @Test public void threePinsUseOneRequestPerEventAndPollsRemainFresh() {
        var api = api();
        // The old poll issued the same board request separately for each pin.
        for (int id = 1; id <= 3; id++) assertNotNull(api.fetchTileProgress(10, id));
        assertEquals(3, requests.size());
        requests.clear();
        var tracker = tracker(api);
        tracker.poll();
        assertEquals(1, requests.size());
        for (int id = 1; id <= 3; id++) assertEquals(id, tracker.pin(id).progress.tileId);
        tracker.poll();
        assertEquals(2, requests.size());
        tracker.pin(3).event = 20;
        requests.clear();
        tracker.poll();
        assertEquals(2, requests.size());
        assertTrue(requests.get(0).url().encodedPath().contains("/10/board"));
        assertTrue(requests.get(1).url().encodedPath().contains("/20/board"));
    }

    @Test public void missionAppearsOnlyAfterTheServerIncludesItForThisCharacter() {
        var client = api();
        assertSame(TileTracker.Progress.GONE, client.fetchTileProgress(10, 9));
        body = "{\"tiles\":[{\"id\":9,\"name\":\"Released mission\",\"status\":\"available\"}]}";
        var released = client.fetchTileProgress(10, 9);
        assertEquals(9, released.tileId);
        assertEquals("Released mission", released.label);
        duringResponse = () -> client.setCurrentRsn("Other");
        assertNull(client.fetchTileProgress(10, 9));
        assertEquals(3, requests.size());
    }

    @Test public void uploadBatchRefreshesOnlyAffectedPinsOncePerEvent() {
        var api = api();
        var tracker = tracker(api);
        tracker.refresh(1);
        tracker.refresh(2);
        tracker.refresh(3);
        assertEquals(3, requests.size());

        requests.clear();
        tracker = tracker(api);
        tracker.refreshTiles(List.of(1, 2, 1, 999));
        assertEquals(1, requests.size());
        assertEquals(1, tracker.pin(1).progress.tileId);
        assertEquals(2, tracker.pin(2).progress.tileId);
        assertNull(tracker.pin(3).progress);

        requests.clear();
        tracker.refreshTiles(List.of());
        tracker.refreshTiles(List.of(999));
        assertTrue(requests.isEmpty());

        tracker.pin(3).event = 20;
        tracker.refreshTiles(List.of(1, 2, 3));
        assertEquals(2, requests.size());
        assertTrue(requests.get(0).url().encodedPath().contains("/10/board"));
        assertTrue(requests.get(1).url().encodedPath().contains("/20/board"));
        assertEquals(3, tracker.pin(3).progress.tileId);
    }

    @Test public void errorsAndRevocationsPreserveTheExistingFailureSemantics() {
        var api = api();
        for (int code : new int[]{401, 403, 404}) {
            status = code;
            var result = api.fetchTileProgresses(10, List.of(1, 2, 3));
            for (int id = 1; id <= 3; id++) assertSame(TileTracker.Progress.GONE, result.get(id));
        }
        status = 503;
        assertTrue(api.fetchTileProgresses(10, List.of(1, 2)).isEmpty());
        status = 200;
        body = "not json";
        assertTrue(api.fetchTileProgresses(10, List.of(1, 2)).isEmpty());
        requests.clear();
        assertTrue(api.fetchTileProgresses(10, List.of()).isEmpty());
        assertTrue(requests.isEmpty());
    }

    @Test public void identityChangeDuringResponseDoesNotPublishPrivateProgress() {
        var api = api();
        duringResponse = () -> api.setCurrentRsn("Other");
        assertTrue(api.fetchTileProgresses(10, List.of(1, 2, 3)).isEmpty());
    }

    @Test public void replacedPinDoesNotReceiveAnOldResponse() {
        var api = api();
        var tracker = tracker(api);
        var old = tracker.pin(1);
        var replacement = new TileTracker.Widget(0, 1, (tile, site) -> site);
        replacement.event = 10;
        tracker.pins.put(1, replacement);
        tracker.applyProgress(old, BingoApiClient.trackerProjection(
            new Gson().fromJson(body, BingoApiClient.TeamBoard.class), 1));
        assertNull(replacement.progress);
        assertNull(old.progress);
    }
}
