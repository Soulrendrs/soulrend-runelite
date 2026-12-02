package com.soulrend;

import com.google.gson.Gson;
import org.junit.Test;
import static org.junit.Assert.*;

/** The sidebar consumes a server-authorized board and strictly public standings. */
public class BingoBoardResponseTest {
    @Test public void readsVisibleProgressAndPublicStandings() {
        String json = "{\"captain\":\"Captain\",\"progress\":{\"visible\":2,\"completed\":1},"
            + "\"standings\":[{\"rank\":1,\"team\":\"Team A\",\"points\":7,\"completed\":3}],"
            + "\"tiles\":[{\"name\":\"Vorkath\",\"status\":\"approved\",\"credited\":true}]}";
        BingoApiClient.TeamBoard board = new Gson().fromJson(json, BingoApiClient.TeamBoard.class);
        assertEquals("Captain", board.captain);
        assertEquals(2, board.progress.visible);
        assertEquals(1, board.progress.completed);
        assertEquals(1, board.standings.size());
        assertEquals(7, board.standings.get(0).points);
        assertEquals("Team A", board.standings.get(0).team);
        assertEquals(1, board.tiles.size());
        assertEquals("Vorkath", board.tiles.get(0).name);
    }

    @Test public void olderBoardResponseRemainsCompatible() {
        BingoApiClient.TeamBoard board = new Gson().fromJson("{\"tiles\":[]}", BingoApiClient.TeamBoard.class);
        assertNull(board.progress);
        assertNull(board.standings);
        assertNotNull(board.tiles);
    }

    @Test public void claimedMissionIsVisibleButNotActionable() {
        String json = "{\"tiles\":[{\"id\":7,\"name\":\"Race\",\"status\":\"locked\",\"credited\":false,"
            + "\"timing\":{\"mission\":true,\"exclusive\":true,\"points\":17,\"mission_status\":\"claimed\","
            + "\"submission_closed\":true,\"winner\":{\"team\":\"Amber\",\"participation_id\":9,\"received_at\":\"2026-12-02T18:00:00Z\"}}}]}";
        var board = new Gson().fromJson(json, BingoApiClient.TeamBoard.class);
        var tile = board.tiles.get(0);
        assertEquals("Claimed by Amber", SoulrendSidebarPanel.bingoStatus(tile));
        assertEquals("First to complete · 17 pts", tile.timing.rewardLabel());
        assertTrue(SoulrendSidebarPanel.matchesObjective(tile, "", "Closed", "All"));
        assertFalse(SoulrendSidebarPanel.matchesObjective(tile, "", "Open", "All"));
        assertEquals(-1.0, SoulrendSidebarPanel.completionRatio(tile), 0.0);
        assertSame(TileTracker.Progress.GONE, BingoApiClient.trackerProjection(board, 7));
        tile.status = "open";
        tile.timing.mission_status = "available";
        tile.timing.submission_closed = false;
        tile.timing.winner = null;
        assertTrue(SoulrendSidebarPanel.matchesObjective(tile, "", "Open", "All"));
        assertNotSame(TileTracker.Progress.GONE, BingoApiClient.trackerProjection(board, 7));
        tile.status = "hidden";
        assertFalse(SoulrendSidebarPanel.matchesObjective(tile, "", "All", "All"));
    }
}
