package com.soulrend;

import org.junit.Test;
import static org.junit.Assert.*;

public class SidebarObjectiveDiscoveryTest {
    @Test public void searchAndFiltersDoNotExposeHiddenTiles() {
        var tile = new BingoApiClient.BoardTile();
        tile.name = "Vorkath kills";
        tile.status = "available";
        tile.objective_type = "boss_kc";
        assertTrue(SoulrendSidebarPanel.matchesObjective(tile, " VORKATH ", "Open", "boss_kc"));
        assertFalse(SoulrendSidebarPanel.matchesObjective(tile, "", "Completed", "All"));
        tile.status = "hidden";
        assertFalse(SoulrendSidebarPanel.matchesObjective(tile, "", "All", "All"));
    }
    @Test public void progressUsesPersonalCreditForSoloObjectives() {
        var tile = new BingoApiClient.BoardTile();
        tile.name = "Test";
        tile.status = "available";
        tile.scope = "solo";
        tile.value_amount = 9L;
        tile.personal_amount = 2L;
        tile.target_amount = 10L;
        assertEquals(0.2, SoulrendSidebarPanel.completionRatio(tile), 0.0001);
        tile.status = "pending";
        assertEquals(-1, SoulrendSidebarPanel.completionRatio(tile), 0);
    }
    @Test public void countdownStopsAtScheduledStart() {
        assertEquals("Starts in 1d 01h 01m 01s", SoulrendSidebarPanel.countdownText(90061, 0));
        assertEquals("Scheduled start reached", SoulrendSidebarPanel.countdownText(10, 11));
    }
}
