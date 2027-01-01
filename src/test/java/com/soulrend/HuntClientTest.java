package com.soulrend;

import com.google.gson.Gson;
import com.soulrend.overhaul.EventKey;
import com.soulrend.overhaul.EventType;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.runelite.api.coords.WorldPoint;
import okhttp3.HttpUrl;
import org.junit.Test;
import static org.junit.Assert.*;

public class HuntClientTest {
	private static final WorldPoint HERE = new WorldPoint(3210, 3424, 0);

	/** Records what was sent; answers come from a queue, or null for no answer at all. */
	private static final class Site implements HuntClient.Session {
		final List<String> sent = new ArrayList<>();
		final ArrayDeque<HuntClient.Reply> replies = new ArrayDeque<>();
		final List<Boolean> present = new ArrayList<>();
		boolean current = true;

		@Override public boolean current() { return current; }
		@Override public HuntClient.Reply read(String known, Boolean here) throws IOException {
			present.add(here);
			return next("read " + known);
		}
		@Override public HuntClient.Reply picture(long round, long player) throws IOException { return next("picture " + round + " " + player); }
		@Override public HuntClient.Reply write(long round, String action, String field, Object value) throws IOException {
			return next(action + " " + round + " " + field + "=" + value);
		}
		private HuntClient.Reply next(String request) throws IOException {
			sent.add(request);
			if (replies.isEmpty()) throw new IOException("offline");
			return replies.remove();
		}
	}

	private static final class Game implements HuntGame {
		final String type;
		final List<String> calls = new ArrayList<>();
		Game(String type) { this.type = type; }
		@Override public String type() { return type; }
		@Override public void roundChanged(HuntRound round) { calls.add(round == null ? "none" : round.round.phase); }
	}

	private final Site site = new Site();
	private final Game hideSeek = new Game("hide_seek"), other = new Game("prop_hunt");
	private long now = 1_000_000;
	private final HuntClient hunts = new HuntClient(() -> site, new Gson(), Runnable::run, Runnable::run, () -> now);
	{ hunts.setGames(List.of(hideSeek, other)); }

	private static String view(String type, long round, String phase, int wrong) {
		return "{\"token\":\"" + round + "-1-" + phase + "-" + wrong + "\",\"server_time_epoch\":1000,"
			+ "\"event\":{\"key\":\"" + type + ":4\",\"type\":\"" + type + "\",\"name\":\"Lost\"},"
			+ "\"round\":{\"id\":" + round + ",\"number\":1,\"phase\":\"" + phase + "\",\"world\":420,\"area_name\":\"Varrock\","
			+ "\"area\":{\"min_x\":3200,\"min_y\":3400,\"max_x\":3300,\"max_y\":3500},"
			+ "\"hiding_ends_epoch\":900,\"seeking_ends_epoch\":1100},"
			+ "\"me\":{\"id\":1,\"role\":\"seeker\",\"can_seek\":true,\"state\":{},\"wrong_guesses\":" + wrong + ",\"guesses_left\":null},"
			+ "\"players\":[{\"id\":2,\"name\":\"Iron Hyger\",\"role\":\"hider\",\"found\":false,\"claim\":\"\",\"can_claim\":true,\"state\":null},"
			+ "{\"id\":1,\"name\":\"Framed\",\"role\":\"seeker\",\"found\":false,\"claim\":\"\",\"can_claim\":false,\"state\":null}],"
			+ "\"hints\":[{\"text\":\"Near water\",\"about\":\"\"}]}";
	}

	private void answer(int status, String body) { site.replies.add(new HuntClient.Reply(status, body)); }
	private void tick() { hunts.tick(420, HERE); }
	private void play(String type) {
		answer(200, view(type, 7, "seeking", 0));
		tick();
	}

	@Test public void onlyTheGameOfTheRoundIsCalled() {
		play("prop_hunt");
		assertEquals(List.of("seeking"), other.calls);
		assertTrue(hideSeek.calls.isEmpty());
		now += HuntClient.PLAYING_MS;
		answer(200, view("hide_seek", 8, "hiding", 0));
		tick();
		assertEquals(List.of("seeking", "none"), other.calls);
		assertEquals(List.of("hiding"), hideSeek.calls);
	}

	@Test public void anUnchangedRoundIsKeptAndPolledSlowly() {
		play("hide_seek");
		tick();
		assertEquals("one read per interval", 1, site.sent.size());
		now += HuntClient.PLAYING_MS;
		answer(200, "{\"token\":\"7-1-seeking-0\",\"unchanged\":true}");
		tick();
		assertEquals("read 7-1-seeking-0", site.sent.get(1));
		assertNotNull(hunts.round());
		assertEquals(1, hideSeek.calls.size());
		now += HuntClient.PLAYING_MS;
		answer(200, "{\"token\":null,\"round\":null}");
		tick();
		assertNull(hunts.round());
	}

	@Test public void aNewRoundIsReadWhenTheWebsiteSaysSo() {
		String none = "{\"token\":null,\"round\":null}";
		answer(200, none);
		tick();
		now += HuntClient.PLAYING_MS;
		tick();
		assertEquals("nothing new, so it waits", 1, site.sent.size());
		hunts.lookSoon();
		answer(200, view("hide_seek", 7, "hiding", 0));
		tick();
		assertNotNull(hunts.round());
		hunts.lookSoon();
		hunts.lookSoon();
		tick();
		assertEquals("many changes are one read", 2, site.sent.size());
	}

	@Test public void theRoleIsToldOncePerRoundAlsoAfterANewLogin() {
		play("hide_seek");
		assertEquals(HuntNews.Kind.NEW_ROUND, hunts.nextNews().kind);
		assertNull(hunts.nextNews());
		hunts.end();
		play("hide_seek");
		assertNull("the same round after a login", hunts.nextNews());
		hunts.end();
		answer(200, view("hide_seek", 8, "finished", 0));
		tick();
		assertNull("a round that is over has no roles", hunts.nextNews());
	}

	@Test public void theRoleComesWhenTheHidingStarts() {
		answer(200, view("hide_seek", 7, "setup", 0));
		tick();
		assertNull("staff are still preparing", hunts.nextNews());
		now += HuntClient.PLAYING_MS;
		answer(200, view("hide_seek", 7, "hiding", 0));
		tick();
		assertEquals(HuntNews.Kind.HIDING_START, hunts.nextNews().kind);
		assertNull(hunts.nextNews());
	}

	@Test public void aHiderSaysOnceThatTheyAreReady() {
		String hiding = view("hide_seek", 7, "hiding", 0).replace("\"role\":\"seeker\",\"can_seek\":true", "\"role\":\"hider\",\"can_seek\":false,\"ready\":false");
		answer(200, hiding);
		tick();
		answer(200, hiding.replace("\"ready\":false", "\"ready\":true"));
		hunts.pressReady();
		assertEquals("ready 7 ready=true", site.sent.get(1));
		hunts.pressReady();
		assertEquals(2, site.sent.size());
	}

	@Test public void aSeekerOrAnOlderWebsiteHasNoReadyButton() {
		answer(200, view("hide_seek", 7, "hiding", 0));
		tick();
		hunts.pressReady();
		assertEquals(1, site.sent.size());
	}

	@Test public void theNextAutomaticRoundIsReadOnTime() {
		answer(200, view("hide_seek", 7, "finished", 0).replace("\"hiding_ends_epoch\"", "\"next_round_epoch\":1004,\"hiding_ends_epoch\""));
		tick();
		assertEquals(4, hunts.round().secondsToNext(now));
		now += 5_000;
		answer(200, view("hide_seek", 8, "hiding", 0));
		tick();
		assertEquals(8, hunts.round().round.id);
	}

	@Test public void outOfGuessesMeansNoMoreGuesses() {
		answer(200, view("prop_hunt", 7, "seeking", 0).replace("\"guesses_left\":null", "\"guesses_left\":2"));
		tick();
		assertEquals(2, hunts.guessesLeft());
		for (int i = 0; i < 4; i++) hunts.reportMiss();
		assertEquals(0, hunts.guessesLeft());
		hunts.nextNews();
		assertEquals("1 guess left.", hunts.nextNews().line);
		assertEquals("You are out of guesses.", hunts.nextNews().line);
		assertNull("the other two were no guesses", hunts.nextNews());
		int sent = site.sent.size();
		hunts.reportFind(2);
		assertEquals(sent, site.sent.size());
	}

	@Test public void theNextPhaseIsReadWhenTheClockRunsOut() {
		answer(200, view("hide_seek", 7, "hiding", 0).replace("\"hiding_ends_epoch\":900", "\"hiding_ends_epoch\":1002"));
		tick();
		now += 2_900;
		tick();
		assertEquals(1, site.sent.size());
		now += 100;
		answer(200, view("hide_seek", 7, "seeking", 0));
		tick();
		assertTrue(hunts.round().seeking());
	}

	@Test public void theNextRoundIsSeenSoonAfterTheLastOne() {
		answer(200, view("hide_seek", 7, "finished", 0));
		tick();
		now += HuntClient.BETWEEN_MS;
		answer(200, view("hide_seek", 7, "finished", 0));
		tick();
		assertEquals(2, site.sent.size());
		answer(200, view("hide_seek", 7, "finished", 0).replace("\"seeking_ends_epoch\":1100", "\"seeking_ends_epoch\":50"));
		now += HuntClient.BETWEEN_MS;
		tick();
		now += HuntClient.BETWEEN_MS;
		tick();
		assertEquals("long over", 3, site.sent.size());
	}

	@Test public void aSiteWithoutHuntsIsNotAskedAgainForEveryChange() {
		answer(404, "{}");
		tick();
		now += 60_000;
		hunts.lookSoon();
		tick();
		assertEquals(1, site.sent.size());
	}

	@Test public void aFindSurvivesALostAnswerAndIsSentOnceMore() {
		play("hide_seek");
		hunts.reportFind(2);
		assertEquals("find 7 hider=2", site.sent.get(1));
		tick();
		assertEquals("waits before trying again", 2, site.sent.size());
		now += 10_000;
		answer(200, view("hide_seek", 7, "finished", 0));
		tick();
		assertEquals("find 7 hider=2", site.sent.get(2));
		tick();
		assertEquals(3, site.sent.size());
	}

	@Test public void aRefusedFindIsExplainedAndNotRepeated() {
		play("hide_seek");
		answer(409, "{\"error\":\"refused\",\"detail\":\"Someone else already found this player.\"}");
		answer(200, view("hide_seek", 7, "seeking", 0));
		hunts.reportFind(2);
		assertEquals("Someone else already found this player.", hunts.notice());
		assertEquals("the round is read again", 3, site.sent.size());
		now += 60_000;
		tick();
		assertFalse(site.sent.get(3).startsWith("find"));
	}

	@Test public void missesAreSentAsATotalBeforeAFind() {
		answer(200, view("prop_hunt", 7, "seeking", 3));
		tick();
		hunts.reportMiss();
		hunts.reportMiss();
		hunts.reportFind(2);
		assertEquals("guesses 7 total=4", site.sent.get(1));
		now += 10_000;
		answer(200, view("prop_hunt", 7, "seeking", 5));
		answer(200, view("prop_hunt", 7, "finished", 5));
		tick();
		assertEquals(List.of("guesses 7 total=5", "find 7 hider=2"), site.sent.subList(2, 4));
	}

	/** The last guess can end the round: a find made before it has to arrive first. */
	@Test public void aMissAfterAFindIsSentAfterIt() {
		play("prop_hunt");
		hunts.reportMiss();
		hunts.reportFind(2);
		hunts.reportMiss();
		now += 10_000;
		answer(200, view("prop_hunt", 7, "seeking", 1));
		answer(200, view("prop_hunt", 7, "seeking", 1));
		answer(200, view("prop_hunt", 7, "finished", 2));
		tick();
		assertEquals(List.of("guesses 7 total=1", "find 7 hider=2", "guesses 7 total=2"), site.sent.subList(2, 5));
	}

	@Test public void anotherCharacterNeverSendsWhatWaited() {
		play("hide_seek");
		hunts.reportFind(2);
		site.current = false;
		now += 60_000;
		tick();
		assertNull(hunts.round());
		assertEquals(List.of("seeking", "none"), hideSeek.calls);
		assertEquals(2, site.sent.size());
	}

	@Test public void aSiteWithoutHuntsIsLeftAlone() {
		answer(404, "{\"error\":\"not_found\"}");
		tick();
		now += HuntClient.UNAVAILABLE_MS - 1;
		tick();
		assertEquals(1, site.sent.size());
	}

	@Test public void placeIsCheckedHere() throws IOException {
		HuntRound round = HuntRound.parse(new Gson(), view("hide_seek", 7, "seeking", 0), now);
		assertEquals("", round.placeWarning(420, HERE));
		assertEquals("Go to world 420", round.placeWarning(301, HERE));
		assertEquals("Go back to Varrock", round.placeWarning(420, new WorldPoint(3000, 3424, 0)));
		HuntRound waiting = HuntRound.parse(new Gson(), view("hide_seek", 7, "hiding", 0), now);
		assertEquals("a seeker waits at home", "", waiting.placeWarning(420, new WorldPoint(3000, 3424, 0)));
		waiting.me.role = "hider";
		assertEquals("Go to Varrock", waiting.placeWarning(420, new WorldPoint(3000, 3424, 0)));
		assertEquals(100, round.secondsLeft(now));
		assertEquals(70, round.secondsLeft(now + 30_000));
		assertNotNull(round.target("iron_hyger"));
		assertNull(round.target("Framed"));
		play("hide_seek");
		assertTrue("no position in any request", site.sent.stream().noneMatch(sent -> sent.contains("3210")));
	}

	@Test public void brokenAnswersAreRefused() {
		String good = view("hide_seek", 7, "seeking", 0);
		for (String bad : new String[]{"", "[]", "{\"round\":{}}", good.replace("\"hide_seek:4\"", "\"prop_hunt:4\""),
				good.replace("\"type\":\"hide_seek\"", "\"type\":\"unknown\""), good.replace("\"players\":[", "\"players\":[null,")}) {
			try {
				HuntRound.parse(new Gson(), bad, now);
				fail("Accepted: " + bad);
			} catch (IOException expected) {
				// Refused, as it should be.
			}
		}
	}

	@Test public void everyKnownTypeHasAPageAndAName() {
		for (EventType type : EventType.values()) {
			assertTrue(new EventKey(type.wire, 3).knownType());
			assertTrue(type.websitePath(3).endsWith("/3/"));
		}
		assertNull(EventType.of("something_new"));
	}

	private static java.awt.image.BufferedImage picture() {
		return new java.awt.image.BufferedImage(200, 200, java.awt.image.BufferedImage.TYPE_INT_RGB);
	}

	@Test public void onlyYesOrNoIsSentAboutWhereAPlayerIs() {
		play("hide_seek");
		now += HuntClient.PLAYING_MS;
		answer(200, view("hide_seek", 7, "seeking", 1));
		tick();
		now += HuntClient.PLAYING_MS;
		answer(200, view("hide_seek", 7, "seeking", 2));
		hunts.tick(420, new WorldPoint(3000, 3000, 0));
		assertEquals(java.util.Arrays.asList(null, true, false), site.present);
	}

	@Test public void aHiderSeesThePictureBeforeItIsSentAndCanTakeItBack() {
		hunts.setCamera(done -> done.accept(picture(), ""));
		String hides = view("hide_seek", 7, "hiding", 0).replace("\"role\":\"seeker\",\"can_seek\":true", "\"role\":\"hider\",\"can_seek\":false,\"may_show_spot\":true");
		answer(200, hides);
		tick();
		hunts.takeSpot();
		assertNotNull(hunts.spot.preview());
		assertEquals(1, site.sent.size());
		answer(200, hides);
		hunts.showSpot();
		assertNull(hunts.spot.preview());
		assertTrue(site.sent.get(1).startsWith("spot 7 image=/9j/"));
		answer(200, hides);
		hunts.hideSpot();
		assertEquals("spot 7 image=", site.sent.get(2));
	}

	@Test public void aGameWithoutPicturesNeverTakesOne() {
		hunts.setCamera(done -> fail());
		answer(200, view("prop_hunt", 7, "hiding", 0).replace("\"role\":\"seeker\",\"can_seek\":true", "\"role\":\"hider\",\"can_seek\":false"));
		tick();
		hunts.takeSpot();
		assertFalse(hunts.mayShowSpot());
	}

	@Test public void aSeekerGetsEachStepOfAPictureOnce() throws IOException {
		String image = "{\"image\":\"" + HuntSpot.encode(picture()) + "\"}", row = "\"found\":false,\"claim\":\"\",\"can_claim\":true";
		answer(200, view("hide_seek", 7, "seeking", 0).replace(row, row + ",\"picture\":0"));
		answer(200, image);
		tick();
		assertEquals("picture 7 2", site.sent.get(1));
		assertNotNull(hunts.spot.of(2));
		now += HuntClient.PLAYING_MS;
		answer(200, view("hide_seek", 7, "seeking", 1).replace(row, row + ",\"picture\":1"));
		answer(404, "{}");
		tick();
		assertEquals(4, site.sent.size());
		assertNotNull("the older part stays", hunts.spot.of(2));
		tick();
		assertEquals(4, site.sent.size());
	}
}
