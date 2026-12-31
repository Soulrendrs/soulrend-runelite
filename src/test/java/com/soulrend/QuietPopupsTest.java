package com.soulrend;

import com.soulrend.BingoApiClient.ConfirmedTile;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.*;

/** When fireworks stay away, and the card after logging in. */
public class QuietPopupsTest {
	@Test public void aFightEndsAfterTenQuietSeconds() {
		var fight = new FightQuiet();
		assertFalse(fight.fighting(1000));
		fight.hit(1000);
		assertTrue(fight.fighting(10_999));
		assertFalse(fight.fighting(11_000));
	}

	private static ConfirmedTile tile(int id, String name, boolean self) {
		var tile = new ConfirmedTile();
		tile.id = id;
		tile.name = name;
		tile.self = self;
		return tile;
	}

	@Test public void welcomeBackNamesOnlyWhatTeammatesFinishedMeanwhile() {
		var finished = List.of(tile(1, "Whip", false), tile(2, "Fangs", false), tile(3, "Mine", true));
		assertTrue("first visit", WelcomeBack.news(null, 7, 10, finished).isEmpty());
		String saved = WelcomeBack.remember(null, List.of(7, 8), 7, 10, new ArrayList<>(List.of(1)), null);
		saved = WelcomeBack.remember(saved, List.of(7, 8), 8, 11, List.of(), null);
		assertEquals("7:10:1;8:11:", saved);
		assertEquals(List.of(finished.get(1)), WelcomeBack.news(saved, 7, 10, finished));
		assertTrue("another team", WelcomeBack.news(saved, 7, 99, finished).isEmpty());
		assertEquals(1, WelcomeBack.news(saved, 8, 11, List.of(tile(5, "New", false))).size());
		assertEquals("ended bingo is forgotten", "8:11:5", WelcomeBack.remember(saved, List.of(8), 8, 11, List.of(5), null));
		assertTrue(SoulrendPlugin.isInternalStateKey(WelcomeBack.key("My name")));
	}

	private static BingoApiClient.UnlockedTile mission(int id, String name) {
		var tile = new BingoApiClient.UnlockedTile();
		tile.id = id;
		tile.item_id = id;
		tile.name = name;
		tile.stage = BingoApiClient.UnlockedTile.MISSION;
		tile.timing = new BingoApiClient.ObjectiveTiming();
		return tile;
	}

	@Test public void welcomeBackMentionsMissionsThatStartedMeanwhileAndCanStillBeDone() {
		var old = mission(20, "Old");
		var expired = mission(21, "Expired");
		expired.timing.expired = true;
		var taken = mission(22, "Taken");
		taken.timing.submission_closed = true;
		var done = mission(23, "Done");
		var fresh = mission(24, "Shard");
		var now = List.of(old, expired, taken, done, fresh);
		var finished = List.of(tile(1, "Whip", false), tile(23, "Done", false));
		String saved = WelcomeBack.remember(null, List.of(7), 7, 10, List.of(1), List.of(old));
		assertEquals("7:10:1,m,m20", saved);
		assertEquals(List.of(fresh), WelcomeBack.missions(saved, 7, 10, now, finished));
		assertTrue("told once", WelcomeBack.missions(WelcomeBack.remember(saved, List.of(7), 7, 10, List.of(1, 23), now), 7, 10, now, finished).isEmpty());
		assertTrue("first visit", WelcomeBack.missions(null, 7, 10, now, finished).isEmpty());
		assertTrue("kept by an older version, which didn't know the missions", WelcomeBack.missions("7:10:1", 7, 10, now, finished).isEmpty());
		assertEquals(1, WelcomeBack.news(saved, 7, 10, finished).size());

		var both = WelcomeBack.card(7, "Team", List.of(tile(1, "Whip", false), tile(9, "Bow", false)), List.of(fresh), null, () -> { });
		assertEquals("Your team finished 2 tiles", both.objective);
		assertEquals("1 new mission", both.badges.get(0).text);
		assertEquals("Welcome back! Your team finished 2 tiles: Whip, Bow. 1 new mission: Shard.", both.chat);
		var only = WelcomeBack.card(7, "Team", List.of(), List.of(fresh, old), null, () -> { });
		assertEquals("2 new missions", only.objective);
		assertEquals(2, only.pictures.size());
		assertTrue(only.badges.isEmpty() && only.names.isEmpty());
	}

	@Test public void welcomeBackPointsAtTheClosestTile() {
		var team = new TeamScreen();
		team.update(7, "Bingo", TeamScreenTest.screen(TeamScreenTest.START), 1);
		var card = WelcomeBack.card(7, "Team", List.of(tile(1, "Whip", false), tile(9, "Bow", false)), List.of(), team.board(), () -> { });
		assertEquals("Welcome back!", BingoCompletionCard.heading(card));
		assertEquals("Your team finished 2 tiles", card.objective);
		assertTrue("the pictures say it", card.names.isEmpty() && card.detail.isEmpty());
		assertEquals(2, card.pictures.size());
		assertEquals("Welcome back! Your team finished 2 tiles: Whip, Bow. Closest: Fangs, 4 / 5.", card.chat);
	}

	@Test public void bigMomentsGetMoreFireworks() {
		assertTrue(CelebrationOverlay.rockets(CelebrationOverlay.TILE, false) < CelebrationOverlay.rockets(CelebrationOverlay.BOARD, false));
		assertTrue(CelebrationOverlay.rockets(CelebrationOverlay.TILE, true) > CelebrationOverlay.rockets(CelebrationOverlay.TILE, false));
	}
}
