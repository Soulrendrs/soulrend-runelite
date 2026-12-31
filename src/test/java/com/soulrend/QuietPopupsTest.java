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
		String saved = WelcomeBack.remember(null, List.of(7, 8), 7, 10, new ArrayList<>(List.of(1)));
		saved = WelcomeBack.remember(saved, List.of(7, 8), 8, 11, List.of());
		assertEquals("7:10:1;8:11:", saved);
		assertEquals(List.of(finished.get(1)), WelcomeBack.news(saved, 7, 10, finished));
		assertTrue("another team", WelcomeBack.news(saved, 7, 99, finished).isEmpty());
		assertEquals(1, WelcomeBack.news(saved, 8, 11, List.of(tile(5, "New", false))).size());
		assertEquals("ended bingo is forgotten", "8:11:5", WelcomeBack.remember(saved, List.of(8), 8, 11, List.of(5)));
		assertTrue(SoulrendPlugin.isInternalStateKey(WelcomeBack.key("My name")));
	}

	@Test public void welcomeBackPointsAtTheClosestTile() {
		var team = new TeamScreen();
		team.update(7, "Bingo", TeamScreenTest.screen(TeamScreenTest.START), 1);
		var card = WelcomeBack.card(7, "Team", List.of(tile(1, "Whip", false), tile(9, "Bow", false)), team.board(), () -> { });
		assertEquals("Welcome back!", BingoCompletionCard.heading(card));
		assertEquals("Your team finished 2 tiles", card.objective);
		assertEquals(List.of("Whip", "Bow"), card.names);
		assertEquals("Closest: Fangs, 4 / 5", card.note);
		assertEquals(2, card.pictures.size());
		assertEquals("Welcome back! Your team finished 2 tiles: Whip, Bow. Closest: Fangs, 4 / 5.", card.chat);
	}

	@Test public void bigMomentsGetMoreFireworks() {
		assertTrue(CelebrationOverlay.rockets(CelebrationOverlay.TILE, false) < CelebrationOverlay.rockets(CelebrationOverlay.BOARD, false));
		assertTrue(CelebrationOverlay.rockets(CelebrationOverlay.TILE, true) > CelebrationOverlay.rockets(CelebrationOverlay.TILE, false));
	}
}
