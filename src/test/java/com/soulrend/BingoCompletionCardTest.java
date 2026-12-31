package com.soulrend;

import java.awt.image.BufferedImage;
import org.junit.Test;
import static org.junit.Assert.*;

public class BingoCompletionCardTest {
    private static BingoBannerQueue.Card card(boolean self, boolean completed, boolean evidence, Long value, Long target) {
        return new BingoBannerQueue.Card("1:2", "An extremely long objective name that must remain inside the card",
            "Team", "Awaiting server confirmation", completed, () -> {}, 0, null, null, evidence,
            self, value, target, 3, "Teammate", "team");
    }

    @Test public void visualVariantsReflectServerState() {
        var own = card(true, false, false, 3L, 5L);
        var team = card(false, false, false, 4L, 5L);
        var done = card(true, true, false, 6L, 5L);
        var evidence = card(true, false, true, 5L, 5L);
        assertEquals("You got closer!", BingoCompletionCard.heading(own));
        assertEquals("Teammate made progress!", BingoCompletionCard.heading(team));
        assertEquals("You finished it!", BingoCompletionCard.heading(done));
        assertEquals("Evidence captured", BingoCompletionCard.heading(evidence));
        assertNotEquals(BingoCompletionCard.accent(own), BingoCompletionCard.accent(team));
        assertNotEquals(BingoCompletionCard.accent(own), BingoCompletionCard.accent(done));
        assertEquals("3 / 5", BingoCompletionCard.progressLabel(own));
        assertEquals(0.6, own.fraction(), 0.0001);
        assertEquals(1.0, done.fraction(), 0.0001);
        assertFalse(evidence.hasProgress());
        assertEquals("", BingoCompletionCard.progressLabel(evidence));
        assertFalse(card(true, false, false, 1L, 0L).hasProgress());
    }

    @Test public void typedProgressDoesNotInventUnits() {
        for (String unit : new String[]{"GP", "sets", "unique items", "XP", "KC", "kills", "items", "<html>invalid"}) {
            var card = new BingoBannerQueue.Card("1:2", "Objective", "Team", "", false,
                () -> {}, 0, null, null, false, true, 5_000_000_000L, 10_000_000_000L,
                0, null, "solo", unit);
            assertEquals("5,000,000,000 / 10,000,000,000" + BingoApiClient.unitSuffix(unit),
                BingoCompletionCard.progressLabel(card));
            var image = new BufferedImage(BingoCompletionCard.WIDTH, BingoCompletionCard.HEIGHT,
                BufferedImage.TYPE_INT_ARGB);
            var g = image.createGraphics();
            try { BingoCompletionCard.paint(g, card, 0, false); }
            finally { g.dispose(); }
        }
    }

    @Test public void cardsGrowWithTheirTextAndOneOfOneNeedsNoBar() {
        var g = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            var card = new BingoBannerQueue.Card("1:2", "Hammer", "Team", "", true, () -> {}, 0, null, null,
                false, false, 1L, 1L, 0, "Momo", "team", "requirements");
            assertEquals("Momo finished it!", BingoCompletionCard.heading(card));
            assertEquals("1 / 1", BingoCompletionCard.progressLabel(card));
            assertEquals(BingoCompletionCard.HEIGHT, BingoCompletionCard.height(g, card));
            card.pictures = BingoCompletionMonitor.pictures(java.util.List.of(2347, 1925, 590));
            assertEquals(3, card.pictures.size());
            assertTrue(BingoCompletionCard.height(g, card) > BingoCompletionCard.HEIGHT);
            assertTrue("one item is the picture itself", BingoCompletionMonitor.pictures(java.util.List.of(2347)).isEmpty());
        } finally {
            g.dispose();
        }
    }

    @Test public void aMissionSaysWhatItIsWorthAndWhenItEnds() {
        var timing = new BingoApiClient.ObjectiveTiming();
        assertEquals("", badges(null));
        assertEquals("", badges(timing));
        timing.points = 25;
        timing.first_bonus = 5;
        timing.expires_at = "1970-01-03T04:00:00+00:00";
        assertEquals("POINTS 25 pts|FIRST_TEAM 1st team +5|TIME 2d 4h", badges(timing));
        timing.exclusive = true;
        timing.expires_at = "1970-01-01T00:59:30+00:00";
        assertEquals("POINTS 25 pts|FIRST_TEAM 1st team only|LAST_HOURS 59m", badges(timing));
        timing.expires_at = "soon";
        assertEquals("POINTS 25 pts|FIRST_TEAM 1st team only", badges(timing));
    }

    private static String badges(BingoApiClient.ObjectiveTiming timing) {
        return BingoCompletionMonitor.missionBadges(timing, 0).stream().map(badge -> badge.kind + " " + badge.text)
            .collect(java.util.stream.Collectors.joining("|"));
    }

    @Test public void itemsAreCenteredOnWhatYouSee() {
        var sprite = new BufferedImage(36, 32, BufferedImage.TYPE_INT_ARGB);
        for (int x = 2; x < 12; x++) for (int y = 20; y < 30; y++) sprite.setRGB(x, y, 0xffff0000);
        var icon = new javax.swing.ImageIcon(sprite);
        assertEquals(new java.awt.Rectangle(2, 20, 10, 10), BingoCompletionCard.visible(icon));
        var card = new BingoBannerQueue.Card("1:unlock:2", "Tile", "Team", "", false, () -> {}, 0, null, null);
        card.icon = icon;
        var image = new BufferedImage(BingoCompletionCard.WIDTH, 120, BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        BingoCompletionCard.paint(g, card, 1000, false);
        g.dispose();
        int left = 999, right = 0, top = 999, bottom = 0;
        for (int x = 0; x < 94; x++) for (int y = 0; y < 120; y++) if (image.getRGB(x, y) == 0xffff0000) {
            left = Math.min(left, x);
            right = Math.max(right, x);
            top = Math.min(top, y);
            bottom = Math.max(bottom, y);
        }
        // The square runs from 11 to 83.
        assertEquals(94, left + right, 1);
        assertEquals(94, top + bottom, 1);
    }

    @Test public void everyEventTypeHasItsPicture() {
        for (var type : com.soulrend.overhaul.EventType.values())
            assertNotNull(type.wire, getClass().getResource("/com/soulrend/events/" + type.wire + ".png"));
    }

    @Test public void manyTilesStayASmallCard() {
        var g = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            var card = new BingoBannerQueue.Card("1:unlock:2", "64 secret tiles", "Team", "", false, () -> {}, 0, null, null);
            card.stage = BingoApiClient.UnlockedTile.SECRET;
            card.names = java.util.Collections.nCopies(64, "A tile with quite a long name");
            card.pictures = BingoCompletionMonitor.pictures(java.util.Collections.nCopies(64, 1));
            assertEquals("Secret tiles unlocked!", BingoCompletionCard.heading(card));
            assertTrue(BingoCompletionCard.height(g, card) <= 130);
        } finally {
            g.dispose();
        }
    }

    @Test public void milestonesHaveTheirOwnHeadingsAndDurations() {
        var finish = new BingoBannerQueue.Card("1:team-finished", "Event", "Team",
            "All objectives confirmed", true, () -> {}, 0, null, null);
        var unlock = new BingoBannerQueue.Card("1:unlock:2", "Next objective", "Team",
            "Now available", false, () -> {}, 0, null, null);
        assertEquals("BINGOOOOO!", BingoCompletionCard.heading(finish));
        assertEquals("New tile unlocked!", BingoCompletionCard.heading(unlock));
        unlock.stage = BingoApiClient.UnlockedTile.SECRET;
        assertEquals("Secret tile unlocked!", BingoCompletionCard.heading(unlock));
        unlock.stage = BingoApiClient.UnlockedTile.FINAL;
        assertEquals("Final tile unlocked!", BingoCompletionCard.heading(unlock));
        unlock.stage = BingoApiClient.UnlockedTile.MISSION;
        assertEquals("New mission!", BingoCompletionCard.heading(unlock));
        String[][] milestones = {{"schedule:1:started", "The event has started!"},
            {"schedule:1:ended", "The bingo has ended"}};
        for (var milestone : milestones) {
            var card = new BingoBannerQueue.Card(milestone[0], "Event", "Team", "", false, () -> {}, 0, null, null);
            assertEquals(milestone[1], BingoCompletionCard.heading(card));
            assertEquals(5000L, card.holdMs());
        }
        assertNotEquals(BingoCompletionCard.accent(finish), BingoCompletionCard.accent(card(true, true, false, 1L, 1L)));
        assertEquals(7000L, finish.holdMs());
        assertEquals(5000L, unlock.holdMs());
        var queue = new BingoBannerQueue();
        queue.offer(card(true, false, false, 1L, 2L));
        queue.offer(unlock);
        queue.offer(finish);
        assertSame(finish, queue.current(1L));
        assertSame(unlock, queue.current(7001L));
    }

    @Test public void eachVariantRendersWithoutAnimationsOrIcon() {
        var cards = new BingoBannerQueue.Card[]{
            card(true, false, false, 3L, 5L), card(false, false, false, 4L, 5L),
            card(true, true, false, 5L, 5L), card(true, false, true, null, null),
            new BingoBannerQueue.Card("1:team-finished", "Event", "Team", "All objectives confirmed", true, () -> {}, 0, null, null),
            new BingoBannerQueue.Card("1:unlock:2", "Next objective", "Team", "Now available", false, () -> {}, 0, null, null)};
        for (var card : cards) {
            var image = new BufferedImage(BingoCompletionCard.WIDTH, BingoCompletionCard.HEIGHT,
                BufferedImage.TYPE_INT_ARGB);
            var graphics = image.createGraphics();
            try {
                BingoCompletionCard.paint(graphics, card, 0, false);
            } finally {
                graphics.dispose();
            }
            assertEquals(255, image.getRGB(160, 60) >>> 24);
        }
    }
}
