package com.soulrend;

import java.awt.image.BufferedImage;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pictures of hiding spots in one round. A hider takes one, sees it first and decides whether seekers get it.
 * Seekers only ever receive the part that the website shows at this moment. Read by the panel from another thread.
 */
final class HuntSpot {
	/** The website shows this part of the picture first. Keep the same as SMALLEST in hunts/spots.py. */
	static final double FIRST_PART = 0.14;

	/** What a seeker sees of one hider's spot. */
	static final class Shown {
		final int step;
		final BufferedImage image;

		Shown(int step, BufferedImage image) {
			this.step = step;
			this.image = image;
		}
	}

	/** Takes a square picture around the player, or answers null with the reason. */
	interface Camera { void take(java.util.function.BiConsumer<BufferedImage, String> done); }

	private volatile BufferedImage preview;
	private final Map<Long, Shown> pictures = new ConcurrentHashMap<>();
	private volatile int changes;

	/** The picture the hider has not decided about yet, or null. */
	BufferedImage preview() { return preview; }
	/** The picture of this hider's spot, or null. */
	BufferedImage of(long hider) {
		Shown shown = pictures.get(hider);
		return shown == null ? null : shown.image;
	}
	/** Differs after every change, so the panel knows when to draw again. */
	int changes() { return changes; }

	void preview(BufferedImage next) {
		preview = next;
		changes++;
	}

	void clear() {
		pictures.clear();
		preview(null);
	}

	/** The next hider whose picture is not the one the website shows now, or null. */
	HuntRound.Player missing(HuntRound round) {
		if (round == null || round.me == null || !round.me.can_seek) return null;
		for (HuntRound.Player player : round.players) {
			Shown shown = pictures.get(player.id);
			if (player.picture == null) {
				if (shown != null) {
					pictures.remove(player.id);
					changes++;
				}
			} else if (shown == null || shown.step != player.picture) return player;
		}
		return null;
	}

	/** Without an image the older one stays. This step is not asked for again. */
	void arrived(long hider, int step, BufferedImage image) {
		pictures.put(hider, new Shown(step, image == null ? of(hider) : image));
		changes++;
	}

	/** The middle of the picture as the seekers see it at first. */
	static BufferedImage first(BufferedImage whole) {
		int size = Math.max(8, (int) (Math.min(whole.getWidth(), whole.getHeight()) * FIRST_PART));
		return whole.getSubimage((whole.getWidth() - size) / 2, (whole.getHeight() - size) / 2, size, size);
	}

	static String encode(BufferedImage image) throws java.io.IOException {
		return Base64.getEncoder().encodeToString(SoulrendPlugin.jpeg(image));
	}

	/** The picture in the website's answer, or null. */
	static BufferedImage decode(com.google.gson.Gson gson, String body) {
		try {
			var answer = gson.fromJson(body, com.google.gson.JsonObject.class);
			byte[] data = Base64.getDecoder().decode(answer.get("image").getAsString());
			BufferedImage image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(data));
			return image == null || image.getWidth() > 1000 || image.getHeight() > 1000 ? null : image;
		} catch (java.io.IOException | RuntimeException e) {
			return null;
		}
	}
}
