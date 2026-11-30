package com.soulrend;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class SoulrendTrackerProjectionTest {
    @Test public void ownBoardProjectionKeepsConfirmationSeparateFromPending() {
        var tile = new BingoApiClient.BoardTile();
        tile.id = 7;
        tile.name = "Vorkath clears";
        tile.status = "pending";
        tile.value_amount = 2L;
        tile.target_amount = 5L;
        tile.projected_amount = 5L;
        tile.personal_amount = 1L;
        tile.scope = "team";
        tile.unit = "clears";
        var board = new BingoApiClient.TeamBoard();
        board.tiles = List.of(tile);
        var p = BingoApiClient.trackerProjection(board, 7);
        assertTrue(p.canonical);
        assertEquals(1, p.teams.size());
        assertTrue(p.teams.get(0).mine);
        assertFalse(p.teams.get(0).complete);
        assertEquals(2L, p.teams.get(0).current);
        assertEquals(Long.valueOf(5), p.projected);
        assertEquals(1L, p.teams.get(0).members.get(0).amount);
        assertFalse(TileTracker.ownTeamDone(p));
        tile.credited = true;
        assertTrue(TileTracker.ownTeamDone(BingoApiClient.trackerProjection(board, 7)));
    }

    @Test public void soloStageDetailIsDistinctFromBestTeamMemberScore() {
        var tile = new BingoApiClient.BoardTile();
        tile.id = 12;
        tile.name = "Combination";
        tile.status = "available";
        tile.scope = "solo";
        tile.value_amount = 2L;
        tile.target_amount = 3L;
        tile.personal_amount = 0L;
        tile.composition_personal = true;
        var stage = new BingoApiClient.ObjectiveStage();
        stage.number = 1;
        stage.needed = 2;
        tile.composition = List.of(stage);
        var board = new BingoApiClient.TeamBoard();
        board.tiles = List.of(tile);
        var progress = BingoApiClient.trackerProjection(board, 12);
        assertTrue(progress.compositionPersonal);
        assertEquals(2L, progress.teams.get(0).current);
        assertEquals(0L, progress.teams.get(0).members.get(0).amount);
        assertEquals(1, progress.composition.get(0).number);
        assertFalse(TileTracker.ownTeamDone(progress));
    }

    @Test public void hiddenLockedAndMissingTilesCannotBeTracked() {
        var tile = new BingoApiClient.BoardTile();
        tile.id = 9;
        tile.name = "Secret";
        var board = new BingoApiClient.TeamBoard();
        board.tiles = List.of(tile);
        for (String status : List.of("hidden", "locked")) {
            tile.status = status;
            assertSame(TileTracker.Progress.GONE, BingoApiClient.trackerProjection(board, 9));
        }
        assertSame(TileTracker.Progress.GONE, BingoApiClient.trackerProjection(board, 10));
        assertNull(BingoApiClient.trackerProjection(null, 9));
    }

    @Test public void releasedPrestartPinShowsNameButNoProgress() {
        var board = new BingoApiClient.TeamBoard();
        board.tiles = java.util.List.of();
        board.start_at_epoch = 1800000000L;
        var tile = new BingoApiClient.PrestartTile();
        tile.id = 41;
        tile.number = 2;
        board.prestart_tiles = java.util.List.of(tile);
        var hidden = BingoApiClient.trackerProjection(board, 41);
        assertEquals("Board position #2", hidden.label);
        assertFalse(hidden.planningReleased);
        tile.name = "Vorkath kills";
        var released = BingoApiClient.trackerProjection(board, 41);
        assertEquals("#2 · Vorkath kills", released.label);
        assertEquals("upcoming", released.phase);
        assertTrue(released.planningReleased);
        assertNull(released.teams);
        assertEquals(0L, released.goal);
    }
}
