package com.soulrend;

import com.soulrend.BingoApiClient.EventStart;
import com.soulrend.overhaul.EventKey;
import com.soulrend.overhaul.EventType;
import java.util.*;
import java.util.concurrent.ScheduledFuture;

/**
 * The one "event has started" popup for every event type. The website says which of the character's
 * events just started or start soon; nothing here knows a type. An event that starts soon is looked at
 * again at that second, so the popup doesn't wait for the next ordinary read.
 */
final class EventStartAnnouncer {
	/** Remembers what was shown across restarts, so reopening RuneLite never repeats a popup. */
	static final String MEMORY_KEY = "announcedEventStarts";
	private static final int REMEMBERED = 30;
	/** The website opens an event within seconds of its time; stop asking when it is really delayed. */
	static final long LOOK_AGAIN_MS = 5_000, GIVE_UP_MS = 60_000;
	/** Spreads the players of one event, so they don't all ask in the same instant. */
	static final long SPREAD_MS = 3_000;

	private final SoulrendPlugin plugin;
	private final Set<String> noticed = new HashSet<>();
	private ScheduledFuture<?> look;
	private long lookAt;

	EventStartAnnouncer(SoulrendPlugin plugin) { this.plugin = plugin; }

	/** The website's list, or for an older website the bingos it marks as just started. */
	static List<EventStart> starts(BingoApiClient.EventList list, String character) {
		var rows = new ArrayList<EventStart>();
		if (list.starts != null) {
			for (var row : list.starts) if (row != null && row.valid()) rows.add(row);
		} else if (list.events != null) {
			for (var event : list.events) {
				if (event == null || !event.just_started || event.id <= 0 || event.name == null || event.name.isBlank()
					|| event.characters == null || event.characters.stream().noneMatch(name -> Rsn.same(character, name))) continue;
				var row = new EventStart();
				row.type = EventKey.CLASSIC_BINGO;
				row.id = event.id;
				row.name = event.name;
				row.started = true;
				rows.add(row);
			}
		}
		return rows;
	}

	/** Worker thread, with every fresh event list. True when an event is started that was not before. */
	boolean observe(BingoApiClient.EventList list, String token, String character) {
		var started = new ArrayList<EventStart>();
		boolean news = false;
		long next = 0, now = SoulrendPlugin.now();
		for (var row : starts(list, character)) {
			if (row.started) {
				started.add(row);
				synchronized (this) { news |= noticed.add(memory(row, character)); }
			} else {
				long at = nextLook(row.start_at_epoch * 1000, now);
				if (at > 0 && (next == 0 || at < next)) next = at;
			}
		}
		lookAgain(next, now, token, character);
		if (news) plugin.eventStarted(token, character);
		if (started.isEmpty()) return news;
		plugin.clientThread.invokeLater(() -> {
			if (!current(token, character) || !Rsn.same(character, plugin.getLocalPlayerName())
				|| !plugin.config.eventStartPopup()) return;
			for (var row : started) if (claim(row, character)) show(row);
		});
		return news;
	}

	/** When to look again for an event that has not opened yet, or 0 for never. */
	static long nextLook(long start, long now) {
		if (start > now) return start;
		return now - start < GIVE_UP_MS ? now + LOOK_AGAIN_MS : 0;
	}

	private synchronized void lookAgain(long at, long now, String token, String character) {
		// A read in between, such as a push, must not keep moving the look it already planned.
		if (look != null && !look.isDone() && at != 0 && lookAt <= at + SPREAD_MS && lookAt >= now) return;
		stop();
		if (at == 0) return;
		lookAt = at + (long) (Math.random() * SPREAD_MS);
		look = plugin.later(() -> plugin.safely("event start", () -> look(token, character)), lookAt - now);
	}

	private void look(String token, String character) {
		synchronized (this) { look = null; }
		if (!current(token, character)) return;
		var list = plugin.apiClient.bingoEvents(token, character);
		if (list != null && list.events != null && current(token, character)
			&& observe(list, token, character)) plugin.automaticEvidence.sync();
	}

	private boolean current(String token, String character) {
		return BingoStartReminder.enabled(plugin) && token.equals(plugin.apiClient.playerToken)
			&& Rsn.same(character, plugin.apiClient.getCurrentRsn());
	}

	/** Forget the planned look; what was announced stays remembered. */
	synchronized void stop() {
		if (look != null) look.cancel(false);
		look = null;
	}

	private static String memory(EventStart row, String character) {
		return Rsn.normalize(character) + "|" + row.type + ":" + row.id + "|" + row.start_at_epoch;
	}

	/** True once per character, event and start, also after a restart. */
	boolean claim(EventStart row, String character) {
		String saved = plugin.cfgGet(MEMORY_KEY), key = memory(row, character);
		var known = new ArrayDeque<String>(saved == null || saved.isBlank() ? List.of() : Arrays.asList(saved.split("\n")));
		if (known.contains(key)) return false;
		known.addLast(key);
		while (known.size() > REMEMBERED) known.removeFirst();
		plugin.cfgSet(MEMORY_KEY, String.join("\n", known));
		return true;
	}

	private void show(EventStart row) {
		// A hunt starts with its first round, and that popup already says what to do.
		var hunts = plugin.hunts;
		if (hunts != null && hunts.plays(row.type)) return;
		plugin.clogBanner.bingoCards.offer(card(row, () -> plugin.bannerSound.playBingoCue(BannerSoundService.BingoCue.EVENT_START)));
		plugin.sendChatMessage(ChatPalette.Tone.DONE, row.name + " has started. Good luck!");
	}

	static BingoBannerQueue.Card card(EventStart row, Runnable onShown) {
		// Not an "<event>:" key: closing a board must not take this card away.
		var card = new BingoBannerQueue.Card("schedule:" + row.type + ":" + row.id + ":started",
			row.name, null, "Good luck!", false, onShown, 0, null, null);
		card.about = EventType.of(row.type);
		return card;
	}
}
