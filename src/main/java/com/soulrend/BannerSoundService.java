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
		MISSION_UNLOCKED("sounds/soulrend-mission-unlocked.wav"),
		SECRET_UNLOCKED("sounds/soulrend-secret-unlocked.wav"),
		FINAL_UNLOCKED("sounds/soulrend-final-unlocked.wav", 3000),
		TEAM_BINGO_COMPLETE("sounds/soulrend-team-bingo-complete.wav", 3000),
		EVENT_START("sounds/soulrend-bingo-start.wav", 3000),
		BINGO_END("sounds/soulrend-bingo-end.wav", 3000),

		// Lower the Better. One accepted kill plays only the highest of its three.
		ATTEMPT_START("sounds/soulrend-attempt-start.wav"),
		ATTEMPT_STOPPED("sounds/soulrend-attempt-stopped.wav"),
		PERSONAL_BEST("sounds/soulrend-personal-best.wav"),
		EVENT_RECORD("sounds/soulrend-event-record.wav", 3000),
		TIME_NEARLY_UP("sounds/soulrend-time-nearly-up.wav"),

		// Hide & Seek and Prop Hunt.
		COUNTDOWN_TICK("sounds/soulrend-countdown-tick.wav", 900),
		HIDING_START("sounds/soulrend-hiding-start.wav"),
		ROUND_START("sounds/soulrend-round-start.wav"),
		NEW_ROUND("sounds/soulrend-new-round.wav"),
		FOUND("sounds/soulrend-found.wav"),
		YOU_WERE_FOUND("sounds/soulrend-you-were-found.wav"),
		WRONG_GUESS("sounds/soulrend-wrong-guess.wav", 1200),
		LAST_HIDER("sounds/soulrend-last-hider.wav"),
		HINT("sounds/soulrend-hint.wav"),
		ROUND_OVER("sounds/soulrend-round-over.wav"),

		// Small extras.
		WELCOME_BACK("sounds/soulrend-welcome-back.wav"),
		CHEER("sounds/soulrend-cheer.wav", 1000),
		NEEDED_ITEM("sounds/soulrend-needed-item.wav", 1000);

		final String resource;
		/** Time kept free before the next cue; at least the clip's own length. */
		final long spacingMs;

		BingoCue(String resource) { this(resource, 2100); }

		BingoCue(String resource, long spacingMs) {
			this.resource = resource;
			this.spacingMs = spacingMs;
		}

		/** A countdown is only right on the second, so it never waits behind another cue. */
		boolean onTheSecond() { return this == COUNTDOWN_TICK || this == ROUND_START; }

		/** Says what the last click did, so it is heard at once or not at all, however fast someone clicks. */
		boolean nowOrNever() { return this == WRONG_GUESS; }

		/** Everyday news. Every other sound is a big moment. */
		boolean small() {
			switch (this) {
				case TEAM_PROGRESS:
				case SELF_PROGRESS:
				case WELCOME_BACK:
				case CHEER:
				case NEEDED_ITEM: return true;
				default: return false;
			}
		}

		/** Whether the player wants to know; the chat line that goes with the sound follows this too. */
		boolean wanted(SoulrendConfig settings) { return settings.sounds() != SoundLevel.BIG_MOMENTS || !small(); }

		boolean enabled(SoulrendConfig settings) { return settings.sounds() != SoundLevel.OFF && wanted(settings); }
	}

	// AudioPlayer starts a clip and returns, so the next cue waits for this one.
	private long bingoAudioReady;

	void playBingoCue(BingoCue cue) {
		queueBingoCue(cue, false);
	}

	/** Preview ignores "Big moments" and uses the current master volume. */
	void previewBingoCue(BingoCue cue) {
		queueBingoCue(cue, true);
	}

	private synchronized void queueBingoCue(BingoCue cue, boolean preview) {
		if (config.sounds() == SoundLevel.OFF || config.bannerSoundVolume() <= 0 || !preview && !cue.enabled(config)) return;
		if (!preview && PopupMood.calm(config)) return;
		if (BannerSoundService.class.getResource(cue.resource) == null) return;
		try {
			long now = System.nanoTime();
			long delay = cueDelay(cue, preview, now);
			if (delay > 0 && !preview && cue.nowOrNever()) return;
			executor().schedule(() -> playBingoCueOnWorker(cue, preview), delay, TimeUnit.NANOSECONDS);
			bingoAudioReady = Math.max(bingoAudioReady, now + delay + TimeUnit.MILLISECONDS.toNanos(cue.spacingMs));
		} catch (RejectedExecutionException ignored) {
		}
	}

	long cueDelay(BingoCue cue, boolean preview, long now) {
		return cue.onTheSecond() && !preview ? 0L : Math.max(0L, bingoAudioReady - now);
	}

	private void playBingoCueOnWorker(BingoCue cue, boolean preview) {
		try {
			if (config.sounds() == SoundLevel.OFF || config.bannerSoundVolume() <= 0 || !preview && !cue.enabled(config)) return;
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
