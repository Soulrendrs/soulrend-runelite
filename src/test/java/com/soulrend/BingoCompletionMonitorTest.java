package com.soulrend;

import com.soulrend.BingoApiClient.CompletionFeed;
import com.soulrend.BingoApiClient.ConfirmedTile;
import com.soulrend.BingoApiClient.UnlockedTile;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;

public class BingoCompletionMonitorTest {
    private static ConfirmedTile tile(int id, String name) {
        var tile = new ConfirmedTile();
        tile.id = id;
        tile.name = name;
        return tile;
    }

    private static CompletionFeed feed(long participation, ConfirmedTile... tiles) {
        var feed = new CompletionFeed();
        feed.participation = participation;
        feed.completed = List.of(tiles);
        return feed;
    }

    @Test
    public void onlyNewConfirmedTilesAppearAndOutagesDoNotReplayHistory() {
        var monitor = new BingoCompletionMonitor(null);
        var historical = tile(1, "Previous tile");
        var latest = tile(2, "Fresh tile");
        assertTrue(monitor.observe(5, feed(10, historical)).isEmpty());
        assertTrue(monitor.observe(5, null).isEmpty());
        assertEquals(List.of(latest), monitor.observe(5, feed(10, historical, latest, latest)));
        assertTrue(monitor.observe(5, feed(10, historical)).isEmpty());
        assertTrue(monitor.observe(5, feed(10, historical, latest)).isEmpty());
    }

    @Test
    public void newTeamsAndSignInScopesStartWithTheirOwnSilentBaseline() {
        var monitor = new BingoCompletionMonitor(null);
        var old = tile(1, "Previous tile");
        var added = tile(2, "New tile");
        monitor.useScope("session", "My_Account");
        assertTrue(monitor.observe(5, feed(10, old)).isEmpty());
        monitor.useScope("session", "my account");
        assertEquals(List.of(added), monitor.observe(5, feed(10, old, added)));
        assertTrue(monitor.observe(5, feed(20, tile(3, "Other team"))).isEmpty());
        monitor.useScope("new session", "My Account");
        assertTrue(monitor.observe(5, feed(20, old, added)).isEmpty());
        monitor.clear();
        assertTrue(monitor.observe(5, feed(20, old, added)).isEmpty());
    }

    @Test
    public void approvedNpcReceiptDoesNotNeedAFeedBaselineOrRepeatInTheFeed() {
        var monitor = new BingoCompletionMonitor(null);
        monitor.useScope("session", "My account");
        var npc = tile(7, "Goblin");
        npc.self = true;
        assertTrue(monitor.rememberUploadedNpc(5, npc));
        assertTrue(monitor.observe(5, feed(10)).isEmpty());
        assertTrue(monitor.observe(5, feed(10, npc)).isEmpty());
        assertTrue(!monitor.rememberUploadedNpc(5, npc));
        var teammate = tile(8, "Teammate's tile");
        assertTrue(!monitor.rememberUploadedNpc(5, teammate));
        assertEquals(List.of(teammate), monitor.observe(5, feed(10, npc, teammate)));
    }

    private static BingoApiClient.ProgressTile progress(int id, long revision, long value) {
        var tile = new BingoApiClient.ProgressTile();
        tile.id = id;
        tile.name = "Coins";
        tile.self = true;
        tile.revision = revision;
        tile.value = value;
        tile.target = 5;
        return tile;
    }

    @Test
    public void confirmedProgressReceiptIsScopedAndDeduplicatedAgainstPolls() {
        var monitor = new BingoCompletionMonitor(null);
        var first = feed(10);
        monitor.observe(5, first);
        monitor.observeProgress(5, first);
        var latest = progress(7, 100, 2);
        assertFalse(monitor.rememberUploadedProgress(5, 20, latest));
        assertTrue(monitor.rememberUploadedProgress(5, 10, latest));
        assertFalse(monitor.rememberUploadedProgress(5, 10, latest));
        assertFalse(monitor.rememberUploadedProgress(5, 10, progress(7, 99, 1)));
        first.progress = List.of(latest);
        assertTrue(monitor.observeProgress(5, first).isEmpty());
        var next = progress(7, 101, 3);
        first.progress = List.of(next);
        assertEquals(List.of(next), monitor.observeProgress(5, first));
        assertFalse(monitor.rememberUploadedProgress(5, 10, latest));
    }

    @Test
    public void correctionsAndEqualTotalsDoNotReplayProgressSounds() {
        var monitor = new BingoCompletionMonitor(null);
        var first = feed(10);
        monitor.observe(5, first);
        first.progress = List.of(progress(7, 100, 3));
        monitor.observeProgress(5, first);
        first.progress = List.of(progress(7, 100, 2));
        assertTrue(monitor.observeProgress(5, first).isEmpty());
        first.progress = List.of(progress(7, 101, 2));
        assertTrue(monitor.observeProgress(5, first).isEmpty());
        var next = progress(7, 102, 4);
        first.progress = List.of(next);
        assertEquals(List.of(next), monitor.observeProgress(5, first));
    }

    @Test
    public void teamChangeDoesNotRetainOldUploadedCompletion() {
        var monitor = new BingoCompletionMonitor(null);
        monitor.observe(5, feed(10));
        var tile = tile(7, "Goblin");
        tile.self = true;
        assertTrue(monitor.rememberUploadedNpc(5, tile));
        monitor.observe(5, feed(20));
        assertEquals(List.of(tile), monitor.observe(5, feed(20, tile)));
    }

    @Test
    public void explicitDenialRetiresTheOldBoardButAnOutageDoesNot() {
        var monitor = new BingoCompletionMonitor(null);
        var old = tile(1, "Old");
        monitor.observe(5, feed(10, old));
        monitor.observe(5, null);
        assertEquals(List.of(tile(2, "New").id), monitor.observe(5, feed(10, old, tile(2, "New")))
            .stream().map(t -> t.id).collect(java.util.stream.Collectors.toList()));
        monitor.observe(5, feed(0));
        assertTrue(monitor.observe(5, feed(10, old, tile(3, "Rejoined"))).isEmpty());
    }

    @Test
    public void correctionsRetireCurrentNotificationWithoutReplayingHistoricalCompletion() {
        var monitor = new BingoCompletionMonitor(null);
        monitor.observe(5, feed(10));
        var completed = tile(7, "Coins");
        assertEquals(List.of(completed), monitor.observe(5, feed(10, completed)));
        assertTrue(monitor.isConfirmed(5, 7));
        monitor.observe(5, feed(10));
        assertFalse(monitor.isConfirmed(5, 7));
        assertTrue(monitor.observe(5, feed(10, completed)).isEmpty());
        assertTrue(monitor.isConfirmed(5, 7));
        var current = feed(10);
        current.progress = List.of(progress(8, 100, 3));
        monitor.observeProgress(5, current);
        assertTrue(monitor.isCurrentProgress(5, 8));
        monitor.observeProgress(5, feed(10));
        assertFalse(monitor.isCurrentProgress(5, 8));
        assertTrue(monitor.observeProgress(5, current).isEmpty());
    }

    private static UnlockedTile unlocked(int id, String name) {
        var tile = new UnlockedTile();
        tile.id = id;
        tile.name = name;
        return tile;
    }

    @Test public void unlocksAreBaselinedDeduplicatedAndScoped() {
        var monitor = new BingoCompletionMonitor(null);
        var root = unlocked(1, "Root");
        var child = unlocked(2, "Child");
        var finished = unlocked(3, "Already completed");
        var initial = feed(10);
        monitor.observe(5, initial);
        assertTrue(monitor.observeUnlocks(5, initial).isEmpty()); // older API
        initial.unlocked = List.of(root);
        assertTrue(monitor.observeUnlocks(5, initial).isEmpty());
        var next = feed(10, tile(3, "Already completed"));
        next.unlocked = List.of(root, child, child, finished);
        monitor.observe(5, next);
        assertEquals(List.of(child), monitor.observeUnlocks(5, next));
        assertTrue(monitor.observeUnlocks(5, null).isEmpty());
        assertTrue(monitor.observeUnlocks(5, next).isEmpty());
        var relock = feed(10);
        relock.unlocked = List.of(root);
        assertTrue(monitor.observeUnlocks(5, relock).isEmpty());
        assertTrue(monitor.observeUnlocks(5, next).isEmpty());
        var otherTeam = feed(20);
        otherTeam.unlocked = List.of(unlocked(4, "Other team"));
        monitor.observe(5, otherTeam);
        assertTrue(monitor.observeUnlocks(5, otherTeam).isEmpty());
    }

    @Test public void teamFinishRequiresObservedTransitionAndDoesNotReplay() {
        var monitor = new BingoCompletionMonitor(null);
        var snapshot = feed(10);
        monitor.observe(5, snapshot);
        assertFalse(monitor.observeTeamFinish(5, snapshot));
        snapshot.team_finished = true;
        assertFalse(monitor.observeTeamFinish(5, snapshot));
        snapshot.team_finished = false;
        assertFalse(monitor.observeTeamFinish(5, snapshot));
        snapshot.team_finished = true;
        assertTrue(monitor.observeTeamFinish(5, snapshot));
        assertFalse(monitor.observeTeamFinish(5, snapshot));
        snapshot.team_finished = false;
        assertFalse(monitor.observeTeamFinish(5, snapshot));
        snapshot.team_finished = true;
        assertFalse(monitor.observeTeamFinish(5, snapshot));
    }

    private static UnlockedTile race(int id, String status, boolean closed, long winner) {
        var tile = unlocked(id, "Mission " + id);
        tile.timing = new BingoApiClient.ObjectiveTiming();
        tile.timing.mission = tile.timing.exclusive = true;
        tile.timing.mission_status = status;
        tile.timing.submission_closed = closed;
        tile.timing.points = 17;
        if (winner > 0) {
            tile.timing.winner = new BingoApiClient.MissionWinner();
            tile.timing.winner.participation_id = winner;
            tile.timing.winner.team = "Team " + winner;
            tile.timing.winner.received_at = "2026-12-02T18:00:00Z";
        }
        return tile;
    }

    @Test public void raceUpdatesUseExistingScopeAndDiscardCorrectedClaims() {
        var monitor = new BingoCompletionMonitor(null);
        var baseline = feed(10);
        baseline.unlocked = List.of(race(1,"claimed",true,20));
        monitor.observe(5,baseline);
        assertTrue(monitor.observeRaces(5,baseline).isEmpty());
        assertTrue(monitor.observeUnlocks(5,baseline).isEmpty());
        var released = feed(10);
        released.unlocked = List.of(race(1,"claimed",true,20),race(2,"available",false,0));
        monitor.observe(5,released);
        var arrivals = monitor.observeRaces(5,released);
        assertEquals(1,arrivals.size());
        assertEquals("released",arrivals.get(0).kind);
        assertTrue(monitor.observeUnlocks(5,released).isEmpty());
        var claimed = feed(10);
        claimed.unlocked = List.of(race(1,"claimed",true,20),race(2,"claimed",true,20));
        monitor.observe(5,claimed);
        var claims = monitor.observeRaces(5,claimed);
        assertEquals(1,claims.size());
        assertEquals("claimed",claims.get(0).kind);
        assertFalse(monitor.isCurrentRaceUpdate(5,arrivals.get(0)));
        assertTrue(monitor.isCurrentRaceUpdate(5,claims.get(0)));
        assertTrue(monitor.observeRaces(5,claimed).isEmpty());
        var reopened = feed(10);
        reopened.unlocked = released.unlocked;
        assertEquals("reopened",monitor.observeRaces(5,reopened).get(0).kind);
        assertFalse(monitor.isCurrentRaceUpdate(5,claims.get(0)));
        var completion = tile(2,"Mission 2");
        completion.self = true;
        var won = feed(10,completion);
        won.unlocked = List.of(race(1,"claimed",true,20),race(2,"won",true,10));
        assertTrue(monitor.observe(5,won).isEmpty()); // no duplicate generic win
        var wins = monitor.observeRaces(5,won);
        assertEquals("won",wins.get(0).kind);
        assertTrue(wins.get(0).self);
        var another = feed(30);
        another.unlocked = List.of(race(3,"won",true,30));
        monitor.observe(5,another);
        assertTrue(monitor.observeRaces(5,another).isEmpty());
        assertFalse(monitor.isCurrentRaceUpdate(5,wins.get(0)));
    }
}
