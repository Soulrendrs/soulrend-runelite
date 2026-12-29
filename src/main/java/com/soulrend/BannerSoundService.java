package com.soulrend;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.audio.AudioPlayer;
import javax.inject.*;
import java.util.concurrent.*;

/** Fixed, packaged notification cues. No file imports or runtime downloads. */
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
		LINE_COMPLETE("sounds/soulrend-line-complete.wav"),
		MISSION_UNLOCKED("sounds/soulrend-mission-unlocked.wav"),
		SECRET_UNLOCKED("sounds/soulrend-secret-unlocked.wav"),
		FINAL_UNLOCKED("sounds/soulrend-final-unlocked.wav", 3000),
		TEAM_BINGO_COMPLETE("sounds/soulrend-team-bingo-complete.wav", 3000),
		BINGO_START("sounds/soulrend-bingo-start.wav", 3000),
		BINGO_END("sounds/soulrend-bingo-end.wav", 3000);

		final String resource;
		/** Time kept free before the next cue; at least the clip's own length. */
		final long spacingMs;

		BingoCue(String resource) { this(resource, 2100); }

		BingoCue(String resource, long spacingMs) {
			this.resource = resource;
			this.spacingMs = spacingMs;
		}

		boolean enabled(SoulrendConfig settings) {
			switch (this) {
				case TEAM_PROGRESS: return settings.teammateProgressSound();
				case SELF_PROGRESS: return settings.ownProgressSound();
				case COMPLETION: return settings.bingoCompletionSound();
				case TEAM_BINGO_COMPLETE: return settings.teamBingoCompleteSound();
				case LINE_COMPLETE: return settings.lineCompleteSound();
				case MISSION_UNLOCKED:
				case SECRET_UNLOCKED:
				case FINAL_UNLOCKED: return settings.bonusUnlockSound();
				case BINGO_START:
				case BINGO_END: return settings.bingoStartEndSound();
				default: return false;
			}
		}
	}

	// AudioPlayer starts a clip and returns, so the next cue waits for this one.
	private long bingoAudioReady;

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
			bingoAudioReady = now + delay + TimeUnit.MILLISECONDS.toNanos(cue.spacingMs);
		} catch (RejectedExecutionException ignored) {
		}
	}

	private void playBingoCueOnWorker(BingoCue cue, boolean preview) {
		try {
			if (!config.bannerSound() || config.bannerSoundVolume() <= 0 || !preview && !cue.enabled(config)) return;
			audioPlayer.play(BannerSoundService.class, cue.resource, gainDb());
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
