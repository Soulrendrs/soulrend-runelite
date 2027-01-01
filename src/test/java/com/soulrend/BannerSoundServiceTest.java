package com.soulrend;

import org.junit.Test;

/**
 * The service is a singleton that outlives a plugin stop/start. Its executor used to stay terminated after
 * shutdown(), so the next banner threw RejectedExecutionException out of the loot handler — before the drop
 * was queued — and the tile showed "complete" in game while nothing reached the site.
 */
public class BannerSoundServiceTest
{
	@Test
	public void executorRestartsAfterShutdown() {
		BannerSoundService sound = new BannerSoundService(new SoulrendConfig() {}, null);
		var first = sound.executor();
		sound.shutdown();
		org.junit.Assert.assertTrue(first.isShutdown());
		var second = sound.executor();
		org.junit.Assert.assertNotSame(first, second);
		org.junit.Assert.assertFalse(second.isShutdown());
		sound.shutdown();
	}

	@Test
	public void defaultVolumeIsTwentyFivePercent() {
		org.junit.Assert.assertEquals(25, new SoulrendConfig() {}.bannerSoundVolume());
	}

	@Test
	public void bigMomentsLeavesOutTheEverydayNews() {
		var small = java.util.EnumSet.of(BannerSoundService.BingoCue.TEAM_PROGRESS, BannerSoundService.BingoCue.SELF_PROGRESS,
			BannerSoundService.BingoCue.WELCOME_BACK, BannerSoundService.BingoCue.CHEER, BannerSoundService.BingoCue.NEEDED_ITEM);
		for (var cue : BannerSoundService.BingoCue.values()) {
			org.junit.Assert.assertTrue(cue.name(), cue.enabled(sounds(SoundLevel.EVERYTHING)));
			org.junit.Assert.assertEquals(cue.name(), !small.contains(cue), cue.enabled(sounds(SoundLevel.BIG_MOMENTS)));
			org.junit.Assert.assertEquals(cue.name(), !small.contains(cue), cue.wanted(sounds(SoundLevel.BIG_MOMENTS)));
			org.junit.Assert.assertFalse(cue.name(), cue.enabled(sounds(SoundLevel.OFF)));
			org.junit.Assert.assertTrue("the chat line still comes without sound", cue.wanted(sounds(SoundLevel.OFF)));
		}
	}

	private static SoulrendConfig sounds(SoundLevel level) {
		return new SoulrendConfig() {
			@Override public SoundLevel sounds() { return level; }
		};
	}

	@Test
	public void calmIsSilentButPreviewsStillPlay() {
		var queued = new java.util.concurrent.atomic.AtomicInteger();
		var sound = new BannerSoundService(new SoulrendConfig() {
			@Override public PopupMood popupMood() { return PopupMood.CALM; }
		}, null);
		sound.audioExecutor = new java.util.concurrent.ScheduledThreadPoolExecutor(0) {
			@Override public java.util.concurrent.ScheduledFuture<?> schedule(Runnable task, long delay, java.util.concurrent.TimeUnit unit) {
				queued.incrementAndGet();
				return null;
			}
		};
		sound.playBingoCue(BannerSoundService.BingoCue.COMPLETION);
		org.junit.Assert.assertEquals(0, queued.get());
		sound.previewBingoCue(BannerSoundService.BingoCue.COMPLETION);
		org.junit.Assert.assertEquals(1, queued.get());
		sound.shutdown();
	}

	@Test
	public void theCountdownNeverWaitsBehindAnotherSound() {
		var sound = new BannerSoundService(new SoulrendConfig() {}, null);
		sound.executor().shutdown();
		sound.audioExecutor = new java.util.concurrent.ScheduledThreadPoolExecutor(0) {
			@Override public java.util.concurrent.ScheduledFuture<?> schedule(Runnable task, long delay, java.util.concurrent.TimeUnit unit) {
				return null;
			}
		};
		long before = System.nanoTime();
		sound.playBingoCue(BannerSoundService.BingoCue.EVENT_START);
		org.junit.Assert.assertEquals(0, sound.cueDelay(BannerSoundService.BingoCue.COUNTDOWN_TICK, false, before));
		org.junit.Assert.assertEquals(0, sound.cueDelay(BannerSoundService.BingoCue.ROUND_START, false, before));
		org.junit.Assert.assertTrue(sound.cueDelay(BannerSoundService.BingoCue.FOUND, false, before) > 2_000_000_000L);
		sound.playBingoCue(BannerSoundService.BingoCue.COUNTDOWN_TICK);
		org.junit.Assert.assertTrue("a tick does not shorten the wait of others",
			sound.cueDelay(BannerSoundService.BingoCue.FOUND, false, before) > 2_000_000_000L);
		sound.shutdown();
	}

	@Test
	public void spamClickingDoesNotQueueWrongGuesses() {
		var sound = new BannerSoundService(new SoulrendConfig() {}, null);
		sound.executor().shutdown();
		int[] planned = {0};
		sound.audioExecutor = new java.util.concurrent.ScheduledThreadPoolExecutor(0) {
			@Override public java.util.concurrent.ScheduledFuture<?> schedule(Runnable task, long delay, java.util.concurrent.TimeUnit unit) {
				planned[0]++;
				return null;
			}
		};
		for (int i = 0; i < 20; i++) sound.playBingoCue(BannerSoundService.BingoCue.WRONG_GUESS);
		org.junit.Assert.assertEquals(1, planned[0]);
		sound.playBingoCue(BannerSoundService.BingoCue.FOUND);
		org.junit.Assert.assertEquals("a find is still heard", 2, planned[0]);
		sound.shutdown();
	}

	@Test
	public void everySoundIsAtMostThreeSecondsAndFitsItsSpacing() throws Exception {
		for (var cue : BannerSoundService.BingoCue.values()) {
			try (var audio = javax.sound.sampled.AudioSystem.getAudioInputStream(
					BannerSoundService.class.getResource(cue.resource))) {
				double ms = 1000.0 * audio.getFrameLength() / audio.getFormat().getFrameRate();
				org.junit.Assert.assertTrue(cue + " lasts " + ms, ms > 0 && ms <= 3000 && ms <= cue.spacingMs);
			}
		}
	}

	@Test
	public void bundledCuesHaveDistinctResourcesAndEnabledDefaults() throws java.io.IOException {
		SoulrendConfig settings = new SoulrendConfig() {};
		java.util.Set<String> resources = new java.util.HashSet<>();
		for (BannerSoundService.BingoCue cue : BannerSoundService.BingoCue.values()) {
			org.junit.Assert.assertTrue(cue.enabled(settings));
			org.junit.Assert.assertTrue(cue.resource.startsWith("sounds/soulrend-"));
			try (java.io.InputStream stream = BannerSoundService.class.getResourceAsStream(cue.resource)) {
				org.junit.Assert.assertNotNull("Missing bundled bingo sound: " + cue.resource, stream);
				byte[] wavHeader = new byte[12];
				org.junit.Assert.assertEquals("Truncated WAV: " + cue.resource, 12, stream.read(wavHeader));
				org.junit.Assert.assertEquals("RIFF", new String(wavHeader, 0, 4, java.nio.charset.StandardCharsets.US_ASCII));
				org.junit.Assert.assertEquals("WAVE", new String(wavHeader, 8, 4, java.nio.charset.StandardCharsets.US_ASCII));
			}
			org.junit.Assert.assertTrue(resources.add(cue.resource));
		}
	}

}
