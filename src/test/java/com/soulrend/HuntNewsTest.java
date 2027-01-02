package com.soulrend;

import com.google.gson.Gson;
import com.soulrend.overhaul.EventType;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.*;

/** The big moments of a round, the same for every game. */
public class HuntNewsTest {
	private static HuntRound round(String phase, long me, String... players) throws Exception {
		var list = new ArrayList<String>();
		for (String player : players) {
			String[] part = player.split(",");
			list.add("{\"id\":" + part[0] + ",\"name\":\"P" + part[0] + "\",\"role\":\"" + part[1] + "\",\"found\":" + part[2] + "}");
		}
		return HuntRound.parse(new Gson(), "{\"token\":\"t\",\"server_time_epoch\":1000,"
			+ "\"event\":{\"key\":\"hide_seek:4\",\"type\":\"hide_seek\",\"name\":\"Hide\"},"
			+ "\"round\":{\"id\":9,\"number\":1,\"phase\":\"" + phase + "\",\"hiding_ends_epoch\":1005,\"seeking_ends_epoch\":1005},"
			+ "\"me\":{\"id\":" + me + ",\"role\":\"" + (me == 1 ? "seeker" : "hider") + "\"},"
			+ "\"players\":[" + String.join(",", list) + "],\"hints\":[]}", 0);
	}

	@Test public void aRoundWithoutGuessesLeftSaysWhyItEnded() throws Exception {
		var start = round("seeking", 1, "1,seeker,false", "2,hider,false");
		var over = round("finished", 1, "1,seeker,false", "2,hider,false");
		assertEquals("Round over! 1 hider was never found.", only(start, over).chat());
		over.round.no_guesses = true;
		assertEquals("Round over! All guesses are used. 1 hider was never found.", only(start, over).chat());
		var card = only(start, over).card(EventType.HIDE_SEEK);
		assertEquals("All guesses are used", card.objective);
		assertEquals("1 hider was never found", card.detail);
	}

	private static HuntNews only(HuntRound before, HuntRound now) {
		var news = HuntNews.between(before, now);
		assertEquals(1, news.size());
		return news.get(0);
	}

	@Test public void everyoneHearsTheirRoleWhenARoundAndTheHidingStart() throws Exception {
		var card = HuntNews.newRound(round("hiding", 1, "1,seeker,false", "2,hider,false"), "Stand next to a hider.", 0)
			.card(EventType.HIDE_SEEK);
		assertEquals("Round 1!", card.heading);
		assertEquals("You seek", card.objective);
		assertEquals("seekers wait first", HuntNews.WAIT, card.detail);
		assertEquals("0:05 until you seek", card.badges.get(0).text);
		var hiding = HuntNews.newRound(round("hiding", 2, "1,seeker,false", "2,hider,false"), "", 0);
		assertEquals("0:05 to hide", hiding.card(EventType.HIDE_SEEK).badges.get(0).text);
		assertEquals("Round 1! You hide this time.", hiding.chat());
		assertFalse("a popup, no large words", hiding.words());
		assertTrue("the role is not told twice", HuntNews.between(round("setup", 2, "1,seeker,false", "2,hider,false"),
			round("hiding", 2, "1,seeker,false", "2,hider,false")).isEmpty());
	}

	@Test public void everyRoleHearsWhatTheClockMeansForThem() throws Exception {
		String[] players = {"1,seeker,false", "2,hider,false"};
		assertEquals("You seek in", HuntPanel.phase(round("hiding", 1, players)));
		assertEquals("Time to hide", HuntPanel.phase(round("hiding", 2, players)));
		assertEquals("Stay hidden for", HuntPanel.phase(round("seeking", 2, players)));
		assertEquals("Time left to seek", HuntPanel.phase(round("seeking", 1, players)));
		var hider = only(round("hiding", 2, players), round("seeking", 2, players));
		assertEquals("Stay put! The seekers are coming.", hider.chat());
		assertEquals("Go!", only(round("hiding", 1, players), round("seeking", 1, players)).title);
	}

	@Test public void popupsSayWhoFoundWhomAndWhatTheRoundWasWorth() throws Exception {
		var start = round("seeking", 2, "1,seeker,false", "2,hider,false", "3,hider,false");
		var found = round("seeking", 2, "1,seeker,false", "2,hider,true", "3,hider,false");
		assertEquals("an older website doesn't say who", "1 hider left", only(start, found).card(EventType.HIDE_SEEK).objective);
		found.players.get(1).found_by = List.of("P1");
		var card = only(start, found).card(EventType.HIDE_SEEK);
		assertEquals("P1", card.objective);
		assertEquals("found you", card.detail);
		var over = round("finished", 2, "1,seeker,false", "2,hider,true", "3,hider,false");
		assertTrue(only(found, over).card(EventType.HIDE_SEEK).badges.isEmpty());
		over.me.points = 5;
		over.me.place = 1;
		over.me.event_points = 12;
		over.me.event_place = 2;
		assertEquals("#2 in the event with 12 points", over.standing());
		assertEquals(List.of("#2 in the event", "5 points", "Best of this round"), only(found, over).card(EventType.HIDE_SEEK).badges.stream()
			.map(badge -> badge.text).collect(java.util.stream.Collectors.toList()));
	}

	@Test public void theEndOfTheEventSaysHowYouDid() throws Exception {
		String[] players = {"1,seeker,false", "2,hider,true"};
		var before = round("finished", 1, players);
		var now = round("finished", 1, players);
		now.round.event_over = true;
		assertEquals("The event is over! See the results on the event page.", only(before, now).chat());
		now.me.event_points = 14;
		now.me.event_place = 2;
		assertEquals("The event is over! You finished #2 with 14 points.", only(before, now).chat());
		now.me.event_place = 1;
		assertEquals("You won", only(before, now).card(EventType.HIDE_SEEK).objective);
		assertTrue("told once", HuntNews.between(now, now).isEmpty());
	}

	@Test public void aNewHintIsToldToWhoSeeks() throws Exception {
		for (boolean seeks : new boolean[]{true, false}) {
			var before = round("seeking", 1, "1,seeker,false", "2,hider,false");
			var after = round("seeking", 1, "1,seeker,false", "2,hider,false");
			after.me.can_seek = seeks;
			var hint = new HuntRound.Hint();
			hint.text = "Near water";
			hint.about = "P2";
			after.hints.add(hint);
			var news = HuntNews.between(before, after);
			assertEquals(seeks ? 1 : 0, news.size());
			if (seeks) assertEquals("New hint about P2! Near water.", news.get(0).chat());
		}
	}

	@Test public void aFindThatStaffCheckIsNotSilent() throws Exception {
		var before = round("seeking", 1, "1,seeker,false", "2,hider,false");
		var sent = round("seeking", 1, "1,seeker,false", "2,hider,false");
		sent.players.get(1).claim = "pending";
		assertEquals("Find sent! P2, staff check it first.", only(before, sent).chat());
		assertTrue(sent.waiting());
		var refused = round("seeking", 1, "1,seeker,false", "2,hider,false");
		refused.players.get(1).claim = "rejected";
		assertEquals(HuntNews.Kind.FIND_REFUSED, only(sent, refused).kind);
		assertTrue(HuntNews.between(refused, refused).isEmpty());
	}

	@Test public void theBoxShowsTheRoleTheClockAndWhatNeedsAttention() throws Exception {
		var g = new BufferedImage(ScreenCard.WIDTH, 200, BufferedImage.TYPE_INT_ARGB).createGraphics();
		try {
			var hider = round("seeking", 2, "1,seeker,false", "2,hider,false");
			assertEquals("You hide", HuntOverlay.role(hider));
			int height = HuntOverlay.card(hider, null, "", -1, 50).height(g);
			hider.players.get(1).found = true;
			assertEquals("You were found", HuntOverlay.role(hider));
			hider.me.can_seek = true;
			assertEquals("found hiders can join in", "You seek", HuntOverlay.role(hider));
			var guesses = HuntOverlay.card(hider, PropCatalog.ALL.get(0).picture(), "Go to world 330", 0, 5);
			assertTrue("one more row", guesses.height(g) > height);
			guesses.paint(g);
		} finally {
			g.dispose();
		}
	}

	@Test public void findsSayWhoAndHowManyAreLeft() throws Exception {
		var start = round("seeking", 1, "1,seeker,false", "2,hider,false", "3,hider,false", "4,hider,false");
		var one = round("seeking", 1, "1,seeker,false", "2,hider,true", "3,hider,false", "4,hider,false");
		var two = round("seeking", 1, "1,seeker,false", "2,hider,true", "3,hider,true", "4,hider,false");
		var news = only(start, one);
		assertEquals(HuntNews.Kind.FOUND, news.kind);
		assertEquals("P2, 2 hiders left", news.line);
		assertEquals(HuntNews.Kind.LAST_HIDER, only(one, two).kind);
		assertTrue(HuntNews.between(two, two).isEmpty());
		assertTrue("a first look is not news", HuntNews.between(null, two).isEmpty());
		var over = round("finished", 1, "1,seeker,false", "2,hider,true", "3,hider,true", "4,hider,false");
		assertEquals("1 hider was never found", only(two, over).line);
	}

	@Test public void theChatboxSaysWhatEachSoundMeans() throws Exception {
		var start = round("seeking", 1, "1,seeker,false", "2,hider,false", "3,hider,false");
		var one = round("seeking", 1, "1,seeker,false", "2,hider,true", "3,hider,false");
		assertEquals("Found! P2, only 1 hider left.", only(start, one).chat());
		assertEquals("Round over! 1 hider was never found.",
			only(one, round("finished", 1, "1,seeker,false", "2,hider,true", "3,hider,false")).chat());
		assertEquals("The round has started. Find them all.",
			only(round("hiding", 1, "1,seeker,false", "2,hider,false", "3,hider,false"), start).chat());
		assertEquals("Wrong guess, that wasn't a hider. 2 guesses left.", HuntNews.wrongGuess(start, 2).chat());
		assertEquals("Wrong guess, that wasn't a hider. You are out of guesses.", HuntNews.wrongGuess(start, 0).chat());
		assertEquals("no limit", "Wrong guess, that wasn't a hider.", HuntNews.wrongGuess(start, -1).chat());
		assertEquals("3 seconds left. Get ready.", new HuntNews(HuntNews.Kind.COUNTDOWN_TICK, 9, "3", "Get ready").chat());
		assertNull("one line per countdown", new HuntNews(HuntNews.Kind.COUNTDOWN_TICK, 9, "2", "Get ready").chat());
	}

	@Test public void everyMomentHasItsSound() {
		for (var kind : HuntNews.Kind.values()) assertNotNull(kind.cue);
	}

	@Test public void aHiderHearsAboutThemselves() throws Exception {
		var start = round("seeking", 2, "1,seeker,false", "2,hider,false", "3,hider,false");
		var found = round("seeking", 2, "1,seeker,false", "2,hider,true", "3,hider,false");
		assertEquals(HuntNews.Kind.YOU_WERE_FOUND, only(start, found).kind);
	}

	@Test public void countsDownOnceAndStartsOnce() throws Exception {
		var heard = new ArrayList<HuntNews.Kind>();
		var overlay = new HuntMomentOverlay(null, news -> heard.add(news.kind));
		var hiding = round("hiding", 1, "1,seeker,false", "2,hider,false");
		for (long now = 0; now <= 6000; now += 100) overlay.follow(hiding, null, now);
		var tick = HuntNews.Kind.COUNTDOWN_TICK;
		assertEquals(List.of(tick, tick, tick, HuntNews.Kind.ROUND_START), heard);
		var seeking = round("seeking", 1, "1,seeker,false", "2,hider,false");
		seeking.round.seeking_ends_epoch = 9000L;
		overlay.follow(seeking, only(hiding, seeking), 6100);
		assertEquals("the website's answer doesn't start it again", 4, heard.size());
		var g = new BufferedImage(HuntMomentOverlay.WIDTH, HuntMomentOverlay.HEIGHT, BufferedImage.TYPE_INT_ARGB).createGraphics();
		HuntMomentOverlay.paint(g, new HuntNews(tick, 9, "3", "Get ready"), 2800);
		g.dispose();
	}

	@Test public void joiningDuringTheLastSecondsDoesNotSayGo() throws Exception {
		var heard = new ArrayList<HuntNews.Kind>();
		new HuntMomentOverlay(null, news -> heard.add(news.kind)).follow(round("hiding", 1, "1,seeker,false"), null, 9000);
		assertTrue(heard.isEmpty());
	}

	@Test public void aFindTellsTheSeekerAboutExtraGuesses() throws Exception {
		var before = round("seeking", 1, "1,seeker,false", "2,hider,false", "3,hider,false", "4,hider,false");
		var now = round("seeking", 1, "1,seeker,false", "2,hider,true", "3,hider,false", "4,hider,false");
		now.round.find_bonus_guesses = 5;
		now.me.guesses_left = 20;
		assertEquals("someone else's find gives nothing", "Found! P2, 2 hiders left.", only(before, now).chat());
		now.players.get(1).claim = "confirmed";
		assertEquals("Found! P2, 2 hiders left. You get 5 extra guesses.", only(before, now).chat());
		assertEquals("+5 extra guesses", only(before, now).card(EventType.PROP_HUNT).badges.get(1).text);
		now.me.guesses_left = null;
		assertEquals("without a limit there is nothing to add", "Found! P2, 2 hiders left.", only(before, now).chat());
	}

	@Test public void hidersWhoAreGoneNoLongerCountAndANewPictureIsAnnounced() throws Exception {
		var before = round("seeking", 1, "1,seeker,false", "2,hider,false", "3,hider,false");
		var now = round("seeking", 1, "1,seeker,false", "2,hider,false", "3,hider,false");
		now.players.get(1).left = true;
		assertEquals("P2 is gone and no longer counts. 1 hider left.", only(before, now).chat());
		assertEquals(1, now.hidden().count());
		assertFalse(now.nobodyOnline());
		now.players.get(2).online = "offline";
		assertTrue(now.nobodyOnline());
		now.players.get(1).left = false;
		now.players.get(1).picture = 0;
		assertEquals("New picture! See part of P2's spot in the side panel.", only(before, now).chat());
	}
}
