package com.soulrend;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.audio.AudioPlayer;
import javax.inject.*;
import java.util.concurrent.*;

/** Four fixed, packaged notification cues. No file imports or runtime downloads. */
@Slf4j
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class BannerSoundService {
	final SoulrendConfig config;
	final AudioPlayer audioPlayer;
	ScheduledExecutorService audioExecutor;

	enum BingoCue {
		TEAM_PROGRESS("sounds/soulrend-teammate-progress.wav"),
		SELF_PROGRESS("sounds/soulrend-personal-progress.wav"),
		COMPLETION("sounds/soulrend-bingo-complete.wav"),
		TEAM_BINGO_COMPLETE("sounds/soulrend-team-bingo-complete.wav");

		final String resource;

		BingoCue(String resource) { this.resource = resource; }

		boolean enabled(SoulrendConfig settings) {
			switch (this) {
				case TEAM_PROGRESS: return settings.teammateProgressSound();
				case SELF_PROGRESS: return settings.ownProgressSound();
				case COMPLETION: return settings.bingoCompletionSound();
				case TEAM_BINGO_COMPLETE: return settings.teamBingoCompleteSound();
				default: return false;
			}
		}
	}

	// AudioPlayer starts a clip and returns. Leave room for the longer team celebration.
	private long bingoAudioReady;
	static long cueSpacingNanos(BingoCue cue) {
		return TimeUnit.MILLISECONDS.toNanos(cue == BingoCue.TEAM_BINGO_COMPLETE ? 4300 : 2100);
	}

	void playBingoCue(BingoCue cue) {
		queueBingoCue(cue, false);
	}

	/** Preview ignores the category switch and uses the current master volume. */
	void previewBingoCue(BingoCue cue) {
		queueBingoCue(cue, true);
	}

	private synchronized void queueBingoCue(BingoCue cue, boolean preview) {
		if (!config.bannerSound() || config.bannerSoundVolume() <= 0 || !preview && !cue.enabled(config)) return;
		if (BannerSoundService.class.getResource(cue.resource) == null) return;
		try {
			long now = System.nanoTime();
			long delay = Math.max(0L, bingoAudioReady - now);
			executor().schedule(() -> playBingoCueOnWorker(cue, preview), delay, TimeUnit.NANOSECONDS);
			bingoAudioReady = now + delay + cueSpacingNanos(cue);
		} catch (RejectedExecutionException ignored) {
		}
	}

	// The longer victory recording is substantially louder than the short cues.
	// Apply a relative trim in addition to the user's master volume, including previews.
	static float cueGainDb(BingoCue cue, float masterGainDb) {
		return cue == BingoCue.TEAM_BINGO_COMPLETE ? Math.max(-80f, masterGainDb - 8f) : masterGainDb;
	}

	private void playBingoCueOnWorker(BingoCue cue, boolean preview) {
		try {
			if (!config.bannerSound() || config.bannerSoundVolume() <= 0 || !preview && !cue.enabled(config)) return;
			audioPlayer.play(BannerSoundService.class, cue.resource, cueGainDb(cue, gainDb()));
		} catch (Exception e) {
			log.warn("Unable to play Soulrend {} cue: {}", cue, e.getMessage());
		}
	}

	synchronized ScheduledExecutorService executor() {
		if (audioExecutor == null || audioExecutor.isShutdown()) {
			audioExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
				var t = new Thread(r, "soulrend-banner-sound");
				t.setDaemon(true);
				return t;
			});
		}
		return audioExecutor;
	}

	float gainDb() {
		int vol = Math.max(0, Math.min(100, config.bannerSoundVolume()));
		return vol <= 0 ? -80f : (float) (20.0 * Math.log10(vol / 100.0));
	}

	synchronized void shutdown() {
		if (audioExecutor != null) {
			audioExecutor.shutdownNow();
			audioExecutor = null;
			bingoAudioReady = 0;
		}
	}
}
