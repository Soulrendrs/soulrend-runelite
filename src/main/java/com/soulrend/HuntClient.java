package com.soulrend;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import net.runelite.api.MenuEntry;
import net.runelite.api.Renderable;
import net.runelite.api.coords.WorldPoint;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.RequestBody;

/**
 * The shared side of every round-based event. It knows no game: the game of the
 * current round is picked by event type from the list it was given.
 *
 * <p>State changes on the client thread. Requests run on the executor, one at a time, and come back
 * through the client thread. No position is ever sent.</p>
 */
final class HuntClient implements HuntGame.Reports {
	static final long PLAYING_MS = 5_000, BETWEEN_MS = 10_000, IDLE_MS = 30_000, UNAVAILABLE_MS = 600_000;
	private static final long JUST_OVER_SECONDS = 900;

	/** The website's answer to one request. */
	static final class Reply {
		final int status;
		final String body;

		Reply(int status, String body) {
			this.status = status;
			this.body = body;
		}
	}

	/** One signed-in character. */
	interface Session {
		boolean current();
		/** @param here whether this player is in the world and the area of the round: yes, no, or null without a round */
		Reply read(String known, Boolean here) throws IOException;
		Reply picture(long roundId, long player) throws IOException;
		Reply write(long roundId, String action, String field, Object value) throws IOException;
	}

	private final java.util.function.Supplier<Session> signIn;
	private final com.google.gson.Gson gson;
	private final Executor executor;
	private final Consumer<Runnable> clientThread;
	private final LongSupplier clock;
	private List<HuntGame> games = List.of();

	private final SyncBackoff backoff = new SyncBackoff(5_000, 300_000);
	private Session session;
	private boolean busy;
	private long nextRead;
	/** Something changed on the website: read before nextRead, but never before the second time here. */
	private boolean soon;
	private long soonest;
	private HuntGame game;
	/** Read by the panel and overlay from other threads. */
	private volatile HuntRound round;
	private volatile String place = "", notice = "";
	/** News that is not on screen yet. */
	private final java.util.Queue<HuntNews> news = new java.util.concurrent.ConcurrentLinkedQueue<>();
	/** The round and player of the last role that was told, so a login in between doesn't tell it again. */
	private String told = "";

	// Waiting to be sent. The server accepts every one of these twice without counting it twice.
	/** Each find with the wrong guesses made before it: the last guess can end the round, so the order matters. */
	private final Map<Long, Integer> finds = new LinkedHashMap<>();
	private volatile int misses;
	private int missesSent;
	private Map<String, Object> state;
	private boolean ready;
	/** The picture to show the seekers, "" to take it back, or null. */
	private String shownSpot;

	final HuntSpot spot = new HuntSpot();
	private HuntSpot.Camera camera;
	private boolean here;

	HuntClient(BingoApiClient api, Executor executor, Consumer<Runnable> clientThread) {
		this(() -> new Site(api), api.gson, executor, clientThread, System::currentTimeMillis);
	}

	HuntClient(java.util.function.Supplier<Session> signIn, com.google.gson.Gson gson, Executor executor,
			Consumer<Runnable> clientThread, LongSupplier clock) {
		this.signIn = signIn;
		this.gson = gson;
		this.executor = executor;
		this.clientThread = clientThread;
		this.clock = clock;
	}

	void setGames(List<HuntGame> games) { this.games = List.copyOf(games); }

	void setCamera(HuntSpot.Camera camera) { this.camera = camera; }

	boolean plays(String type) { return games.stream().anyMatch(game -> game.type().equals(type)); }

	HuntRound round() { return round; }
	/** What the player has to put right, such as where to go, or "". */
	String place() { return place; }
	/** Why the last report was refused, or "". */
	String notice() { return notice; }
	/** The next thing that happened in this round, each once, or null. */
	HuntNews nextNews() { return news.poll(); }
	/** Wrong guesses this player may still make, or -1 without a limit. Counts the ones still being sent. */
	int guessesLeft() {
		HuntRound now = round;
		return now == null || now.me == null || now.me.guesses_left == null ? -1
			: Math.max(0, now.me.guesses_left - Math.max(0, misses - now.me.wrong_guesses));
	}
	HuntGame game() { return round == null ? null : game; }

	// Game events ---------------------------------------------------------------

	/** Once per game tick while logged in. */
	void tick(int world, WorldPoint position) {
		if (session == null || !session.current()) {
			end();
			Session next = signIn.get();
			if (!next.current()) return;
			session = next;
			nextRead = soonest = 0;
			backoff.reset();
		}
		HuntRound now = round;
		here = now != null && now.placeWarning(world, position).isEmpty();
		place = now == null ? "" : now.placeWarning(world, position);
		if (now != null && game != null && place.isEmpty()) place = game.warning(now);
		work();
	}

	void clientTick() { if (round != null && game != null) game.clientTick(); }
	void menuOpened(MenuEntry[] entries) { if (round != null && game != null) game.menuOpened(entries); }
	boolean draw(Renderable renderable, boolean ui) { return round == null || game == null || game.draw(renderable, ui); }

	/** The website says something changed, such as a new round. From any thread. */
	void lookSoon() { clientThread.accept(() -> soon = true); }

	/** Logout, hop or plugin off. */
	void end() {
		session = null;
		show(null);
	}

	// Reports -------------------------------------------------------------------

	@Override public void reportFind(long hiderId) {
		if (round == null || !round.mayFind() || guessesLeft() == 0) return;
		notice = "";
		finds.putIfAbsent(hiderId, misses);
		work();
	}

	@Override public void reportMiss() {
		if (round == null || !round.mayFind() || guessesLeft() == 0) return;
		misses++;
		news.add(HuntNews.wrongGuess(round, guessesLeft()));
		work();
	}

	@Override public void setState(Map<String, Object> next) {
		if (round == null || !round.hider()) return;
		notice = "";
		state = new LinkedHashMap<>(next);
		work();
	}

	/** The button in the side panel. From any thread. */
	void pressReady() { clientThread.accept(this::reportReady); }

	/** This hider is in their spot. Seeking starts as soon as every hider says so. Client thread. */
	void reportReady() {
		if (round == null || !round.mayGetReady()) return;
		notice = "";
		ready = true;
		work();
	}

	/** Whether this hider may show a picture of their spot now. */
	boolean mayShowSpot() {
		HuntRound now = round;
		return camera != null && now != null && now.hider() && now.me.may_show_spot && !now.out() && (now.hiding() || now.seeking());
	}

	/** The buttons for the picture in the side panel. From any thread. Nothing is sent before the hider saw it and agreed. */
	void takeSpot() {
		clientThread.accept(() -> {
			if (!mayShowSpot()) return;
			long id = round.round.id;
			camera.take((image, problem) -> {
				if (round == null || round.round.id != id) return;
				notice = problem;
				if (image != null) spot.preview(image);
			});
		});
	}

	void dropSpot() { clientThread.accept(() -> spot.preview(null)); }

	void showSpot() {
		clientThread.accept(() -> {
			var image = spot.preview();
			if (image == null || !mayShowSpot()) return;
			try {
				shownSpot = HuntSpot.encode(image);
			} catch (IOException e) {
				notice = "That picture didn't work. Take another one.";
			}
			spot.preview(null);
			work();
		});
	}

	void hideSpot() {
		clientThread.accept(() -> {
			if (!mayShowSpot()) return;
			shownSpot = "";
			work();
		});
	}

	// Requests ------------------------------------------------------------------

	private void work() {
		long now = clock.getAsLong();
		if (busy || session == null || !backoff.ready(now)) return;
		Session current = session;
		HuntRound shown = round;
		if (shown != null && state != null) {
			Map<String, Object> sending = state;
			send(current, shown, "state", "state", sending, () -> { if (state == sending) state = null; });
		} else if (shown != null && ready) {
			send(current, shown, "ready", "ready", true, () -> ready = false);
		} else if (shown != null && (finds.isEmpty() ? misses : finds.values().iterator().next()) > missesSent) {
			int total = finds.isEmpty() ? misses : finds.values().iterator().next();
			send(current, shown, "guesses", "total", total, () -> missesSent = Math.max(missesSent, total));
		} else if (shown != null && !finds.isEmpty()) {
			long hider = finds.keySet().iterator().next();
			send(current, shown, "find", "hider", hider, () -> finds.remove(hider));
		} else if (shown != null && shownSpot != null) {
			String sending = shownSpot;
			send(current, shown, "spot", "image", sending, () -> { if (sending.equals(shownSpot)) shownSpot = null; });
		} else if (spot.missing(shown) != null) {
			fetch(current, shown, spot.missing(shown));
		} else if (now >= nextRead || soon && now >= soonest) {
			String known = shown == null ? null : shown.token;
			Boolean present = shown == null ? null : here;
			busy = true;
			soon = false;
			run(current, () -> current.read(known, present), () -> { });
		}
	}

	private void send(Session current, HuntRound shown, String action, String field, Object value, Runnable settled) {
		busy = true;
		run(current, () -> current.write(shown.round.id, action, field, value), settled);
	}

	private void fetch(Session current, HuntRound shown, HuntRound.Player hider) {
		busy = true;
		int step = hider.picture;
		executor.execute(() -> {
			Reply reply = null;
			try {
				reply = current.picture(shown.round.id, hider.id);
			} catch (IOException | RuntimeException e) {
				// Like every other request: try again later.
			}
			int status = reply == null ? 0 : reply.status;
			var image = status == 200 ? HuntSpot.decode(gson, reply.body) : null;
			clientThread.accept(() -> {
				busy = false;
				if (session != current || !current.current()) return;
				if (status == 0 || status == 429 || status >= 500) {
					backoff.onFailure(clock.getAsLong());
					return;
				}
				backoff.onSuccess();
				if (round != null && round.round.id == shown.round.id) spot.arrived(hider.id, step, image);
				work();
			});
		});
	}

	private interface Call { Reply make() throws IOException; }

	private void run(Session current, Call call, Runnable settled) {
		executor.execute(() -> {
			Reply reply = null;
			try {
				reply = call.make();
			} catch (IOException | RuntimeException e) {
				// No usable answer: keep what waits and try again later.
			}
			Reply answer = reply;
			clientThread.accept(() -> {
				busy = false;
				if (session != current || !current.current()) return;
				finish(answer, settled);
			});
		});
	}

	private void finish(Reply reply, Runnable settled) {
		long now = clock.getAsLong();
		int status = reply == null ? 0 : reply.status;
		if (status == 0 || status == 429 || status >= 500) {
			backoff.onFailure(now);
			return;
		}
		backoff.onSuccess();
		if (status == 404 && round == null || status == 401) {
			// No such feature on this site, or signed out. Look again much later.
			show(null);
			nextRead = soonest = now + UNAVAILABLE_MS;
			return;
		}
		// Refused reports are settled too: sending the same thing again would not change the answer.
		settled.run();
		if (status != 200) {
			notice = refusal(reply.body);
			nextRead = 0;
			work();
			return;
		}
		try {
			HuntRound next = HuntRound.parse(gson, reply.body, now);
			boolean unchanged = next.round == null && round != null && round.token.equals(next.token);
			if (!unchanged) show(next.round == null ? null : next);
			soonest = now + PLAYING_MS;
			nextRead = now + (round == null ? IDLE_MS : !round.finished() ? PLAYING_MS : justOver(now) ? BETWEEN_MS : IDLE_MS);
			// The clock runs out before the next look: look then, or the old phase stays on screen for seconds.
			long left = round == null ? 0 : Math.max(round.secondsLeft(now), round.secondsToNext(now)) * 1000 + 1000;
			if (left > 1000) nextRead = Math.min(nextRead, now + left);
			else if (round != null && round.secondsToNext(now) == 0) nextRead = Math.min(nextRead, now + PLAYING_MS);
		} catch (IOException e) {
			backoff.onFailure(now);
			return;
		}
		work();
	}

	/** The next round of an evening starts within minutes, and its time to hide is short. */
	private boolean justOver(long now) {
		Long end = round.round.seeking_ends_epoch;
		return end != null && round.server_time_epoch + (now - round.receivedAt) / 1000 - end < JUST_OVER_SECONDS;
	}

	private String refusal(String body) {
		try {
			var answer = gson.fromJson(body, com.google.gson.JsonObject.class);
			String detail = answer == null || !answer.has("detail") ? "" : answer.get("detail").getAsString();
			return detail.length() > 200 ? "" : detail;
		} catch (RuntimeException e) {
			return "";
		}
	}

	private void show(HuntRound next) {
		HuntRound before = round;
		if (before == null && next == null) return;
		boolean same = before != null && next != null && before.round.id == next.round.id;
		if (!same) {
			finds.clear();
			state = null;
			ready = false;
			shownSpot = null;
			spot.clear();
			misses = missesSent = 0;
			notice = place = "";
			news.clear();
		} else news.addAll(HuntNews.between(before, next));
		if (next != null && next.me != null) {
			missesSent = Math.max(missesSent, next.me.wrong_guesses);
			misses = Math.max(misses, missesSent);
		}
		HuntGame nextGame = next == null ? null : games.stream()
			.filter(candidate -> candidate.type().equals(next.event.type)).findFirst().orElse(null);
		HuntGame oldGame = game;
		round = next;
		game = nextGame;
		if (oldGame != null && oldGame != nextGame) oldGame.stop();
		if (nextGame != null) nextGame.roundChanged(next);
		// A round that is only being prepared is no news yet: the role comes with the clock, and only once.
		if (next == null || next.me == null || next.setup() || next.finished()) return;
		String role = next.round.id + ":" + next.me.id;
		if (role.equals(told)) return;
		told = role;
		news.add(HuntNews.newRound(next, nextGame == null ? "" : nextGame.tip(next.hider()), clock.getAsLong()));
	}

	/** The website, for one signed-in character. Blocking; only the executor calls it. */
	private static final class Site implements Session {
		static final String PATH = "/api/runelite/v1/hunts/";
		private final BingoApiClient api;
		private final SignedInIdentity identity;

		Site(BingoApiClient api) {
			this.api = api;
			identity = new SignedInIdentity(api);
		}

		@Override public boolean current() { return identity.current(); }

		@Override public Reply read(String known, Boolean here) throws IOException {
			var url = HttpUrl.get(BingoApiClient.site() + PATH + "current").newBuilder()
				.addQueryParameter("character", identity.character);
			if (known != null) url.addQueryParameter("known", known);
			if (here != null) url.addQueryParameter("here", here ? "1" : "0");
			return request(BingoApiClient.plainRequest(url.build().toString()).get());
		}

		@Override public Reply picture(long roundId, long player) throws IOException {
			return request(BingoApiClient.plainRequest(HttpUrl.get(BingoApiClient.site() + PATH + "rounds/" + roundId + "/pictures/" + player)
				.newBuilder().addQueryParameter("character", identity.character).build().toString()).get());
		}

		@Override public Reply write(long roundId, String action, String field, Object value) throws IOException {
			return request(BingoApiClient.plainRequest(BingoApiClient.site() + PATH + "rounds/" + roundId + "/" + action)
				.post(RequestBody.create(BingoApiClient.JSON,
					api.gson.toJson(Map.of("character", identity.character, field, value)))));
		}

		private Reply request(Request.Builder request) throws IOException {
			if (!identity.current()) throw new IOException("Signed-in character changed");
			return api.execute(api.readClient, request.header("Authorization", "Bearer " + identity.token),
				(response, body) -> new Reply(response.code(), body));
		}
	}
}
