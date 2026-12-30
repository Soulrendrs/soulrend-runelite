package com.soulrend;

import com.soulrend.BingoApiClient.ConfirmedTile;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

import static org.junit.Assert.*;

/** Popups that wait during a fight, and the card after logging in. */
public class QuietPopupsTest {
	private static BingoBannerQueue.Card card(String key, String name, boolean completed, Runnable shown) {
		return new BingoBannerQueue.Card(key, name, "Team", "", completed, shown, 0, null, null, false, true, 1L, 5L, 0, null, "team");
	}

	@Test public void aFightEndsAfterTenQuietSeconds() {
		var fight = new FightQuiet(() -> true);
		assertFalse(fight.hold(1000));
		fight.hit(1000);
		assertTrue(fight.hold(1000));
		assertTrue(fight.hold(10_999));
		assertFalse(fight.hold(11_000));
		var off = new FightQuiet(() -> false);
		off.hit(1000);
		assertFalse(off.hold(1001));
		assertTrue(off.fighting(1001));
	}

	@Test public void longTrainingLetsNewsThroughEveryFiveMinutes() {
		var fight = new FightQuiet(() -> true);
		int let = 0;
		for (long now = 0; now <= 900_000; now += 1000) {
			fight.hit(now);
			if (!fight.hold(now)) let++;
		}
		assertEquals(3, let);
	}

	@Test public void whatWaitedComesTogetherInOneCard() {
		var queue = new BingoBannerQueue();
		var said = new ArrayList<String>();
		queue.chatbox = said::add;
		var sounds = new AtomicInteger();
		var other = new AtomicInteger();
		queue.offer(card("1:1", "Whip", true, sounds::incrementAndGet));
		queue.offer(card("1:2", "Fangs", true, other::incrementAndGet));
		queue.offer(card("1:3", "Visage", false, other::incrementAndGet));
		assertNull(queue.current(100, true));
		var card = queue.current(20_000, false);
		assertEquals("While you were fighting", BingoCompletionCard.heading(card));
		assertEquals("2 tiles finished, 1 tile closer", card.objective);
		assertEquals("Whip +2 more", card.detail);
		assertEquals(1, sounds.get());
		assertEquals("only the most important one plays", 0, other.get());
		assertNull(queue.current(40_000, false));
		assertEquals("once, with the sound", List.of("While you were fighting: 2 tiles finished, 1 tile closer."), said);
	}

	@Test public void oneWaitingCardStaysItselfAndTheWholeBoardKeepsItsOwn() {
		var queue = new BingoBannerQueue();
		queue.offer(card("1:1", "Whip", true, () -> { }));
		assertNull(queue.current(100, true));
		assertEquals("BINGOOOOO!", BingoCompletionCard.heading(queue.current(200, false)));
		queue.clear();
		queue.offer(card("1:1", "Whip", true, () -> { }));
		queue.offer(card("1:2", "Fangs", true, () -> { }));
		queue.offer(card("1:team-finished", "Bingo", true, () -> { }));
		assertNull(queue.current(300, true));
		assertTrue(queue.current(400, false).teamFinished());
		assertEquals("2 tiles finished", queue.current(8_000, false).objective);
	}

	@Test public void aCardOnScreenFinishesWhenAFightStarts() {
		var queue = new BingoBannerQueue();
		var card = card("1:1", "Whip", true, () -> { });
		queue.offer(card);
		assertSame(card, queue.current(100, false));
		assertSame(card, queue.current(200, true));
		assertNull(queue.current(100 + card.holdMs(), true));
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
		assertEquals("Closest: Fangs, 4 / 5", card.detail);
		assertEquals("Welcome back! Your team finished 2 tiles. Closest: Fangs, 4 / 5.", card.chat);
	}

	@Test public void bigMomentsGetMoreFireworks() {
		assertTrue(CelebrationOverlay.rockets(CelebrationOverlay.TILE, false) < CelebrationOverlay.rockets(CelebrationOverlay.LINE, false));
		assertTrue(CelebrationOverlay.rockets(CelebrationOverlay.LINE, false) < CelebrationOverlay.rockets(CelebrationOverlay.BOARD, false));
		assertTrue(CelebrationOverlay.rockets(CelebrationOverlay.TILE, true) > CelebrationOverlay.rockets(CelebrationOverlay.TILE, false));
	}
}
