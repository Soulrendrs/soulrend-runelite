package com.soulrend;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BingoObjectiveArtworkPathTest {
    @Test
    public void onlyAllowsSameOriginObjectiveArtworkPaths() {
        assertTrue(BingoApiClient.isBingoIconPath("/runescape-assets/npc-icon/655/"));
        assertTrue(BingoApiClient.isBingoIconPath("/static/runelite-items/526.png"));
        assertFalse(BingoApiClient.isBingoIconPath("//other.example/runescape-assets/npc-icon/655/"));
        assertFalse(BingoApiClient.isBingoIconPath("/runescape-assets/npc-icon/655/../"));
        assertFalse(BingoApiClient.isBingoIconPath("/runescape-assets/npc-icon/655/?url=example"));
        assertTrue(BingoApiClient.isBingoIconPath("/runescape-assets/objective-icon/all/526-532/2/"));
        assertTrue(BingoApiClient.isBingoIconPath("/runescape-assets/objective-icon/loot/none/0/"));
        assertFalse(BingoApiClient.isBingoIconPath("/runescape-assets/objective-icon/arbitrary/none/0/"));
        assertFalse(BingoApiClient.isBingoIconPath("/runescape-assets/objective-icon/all/1-2-3-4-5/5/"));
        assertFalse(BingoApiClient.isBingoIconPath("/runescape-assets/objective-icon/all/1/129/"));
        assertFalse(BingoApiClient.isBingoIconPath("/runescape-assets/objective-icon/loot/none/0/?extra=1"));
        assertFalse(BingoApiClient.isBingoIconPath(null));
    }
}
