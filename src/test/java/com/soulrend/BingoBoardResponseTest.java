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

    @Test public void cappedNpcPoolRemainsOpenUntilServerConfirmsTeamRequirements() {
        String json = "{\"tiles\":[{\"id\":7,\"name\":\"NPC pool\",\"status\":\"open\",\"scope\":\"team\","
            + "\"unit\":\"kills\",\"value_amount\":6,\"target_amount\":6,\"credited\":false,"
            + "\"personal_amount\":3,\"npc_strategy\":\"quantity\","
            + "\"npc_requirements\":[{\"name\":\"Man\",\"value\":8},{\"name\":\"Goblin\",\"value\":2}],"
            + "\"collaboration\":{\"minimum_players\":3,\"qualifying_players\":2,\"minimum_each\":2,\"maximum_each\":3}}]}";
        BingoApiClient.TeamBoard board = new Gson().fromJson(json, BingoApiClient.TeamBoard.class);
        var tile = board.tiles.get(0);
        assertEquals("2 / 3 teammates · 2 each kills", tile.collaboration.summary(tile.unit));
        assertEquals("Cap · 3 kills / player", SoulrendSidebarPanel.contributionCapText(tile));
        var progress = BingoApiClient.trackerProjection(board, 7);
        assertEquals(Long.valueOf(3), progress.maximumEach);
        assertEquals("quantity", progress.npcStrategy);
        assertEquals(8L, progress.npcRequirements.get(0).value);
        assertFalse(progress.teams.get(0).complete);
        assertEquals(tile.collaboration.summary(tile.unit), progress.collaboration.summary(progress.unit));
        tile.status = "hidden";
        assertNull(SoulrendSidebarPanel.collaborationProgressText(tile));
        assertSame(TileTracker.Progress.GONE, BingoApiClient.trackerProjection(board, 7));
    }
}
