package com.soulrend;

import com.google.gson.Gson;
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

	@Test public void findsSayWhoAndHowManyAreLeft() throws Exception {
		var start = round("seeking", 1, "1,seeker,false", "2,hider,false", "3,hider,false", "4,hider,false");
		var one = round("seeking", 1, "1,seeker,false", "2,hider,true", "3,hider,false", "4,hider,false");
		var two = round("seeking", 1, "1,seeker,false", "2,hider,true", "3,hider,true", "4,hider,false");
		var news = HuntNews.between(start, one);
		assertEquals(HuntNews.Kind.FOUND, news.kind);
		assertEquals("P2, 2 hiders left", news.line);
		assertEquals(HuntNews.Kind.LAST_HIDER, HuntNews.between(one, two).kind);
		assertNull(HuntNews.between(two, two));
		assertNull("a first look is not news", HuntNews.between(null, two));
		var over = round("finished", 1, "1,seeker,false", "2,hider,true", "3,hider,true", "4,hider,false");
		assertEquals("1 hider was never found", HuntNews.between(two, over).line);
	}

	@Test public void theChatboxSaysWhatEachSoundMeans() throws Exception {
		var start = round("seeking", 1, "1,seeker,false", "2,hider,false", "3,hider,false");
		var one = round("seeking", 1, "1,seeker,false", "2,hider,true", "3,hider,false");
		assertEquals("Found! P2, 1 hider left. Only the last hider remains.", HuntNews.between(start, one).chat());
		assertEquals("Round over! 1 hider was never found.",
			HuntNews.between(one, round("finished", 1, "1,seeker,false", "2,hider,true", "3,hider,false")).chat());
		assertEquals("The round has started. Find them all.",
			HuntNews.between(round("hiding", 1, "1,seeker,false", "2,hider,false", "3,hider,false"), start).chat());
		assertEquals("Wrong guess, that wasn't a hider.", HuntNews.wrongGuess(start).chat());
		assertEquals("3 seconds left. Get ready.", new HuntNews(HuntNews.Kind.COUNTDOWN_TICK, 9, "3", "Get ready").chat());
		assertNull("one line per countdown", new HuntNews(HuntNews.Kind.COUNTDOWN_TICK, 9, "2", "Get ready").chat());
	}

	@Test public void everyMomentHasItsSound() {
		for (var kind : HuntNews.Kind.values()) assertNotNull(BannerSoundService.BingoCue.valueOf(kind.name()));
	}

	@Test public void aHiderHearsAboutThemselves() throws Exception {
		var start = round("seeking", 2, "1,seeker,false", "2,hider,false", "3,hider,false");
		var found = round("seeking", 2, "1,seeker,false", "2,hider,true", "3,hider,false");
		assertEquals(HuntNews.Kind.YOU_WERE_FOUND, HuntNews.between(start, found).kind);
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
		overlay.follow(seeking, HuntNews.between(hiding, seeking), 6100);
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
}
