package com.soulrend;

import lombok.RequiredArgsConstructor;
import com.google.gson.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;

/**
 * The site's live channel: a socket that sends the team's progress, the
 * board and pinned-tile numbers as they change (docs/PLUGIN_WIRE.md), so the polls can slow right
 * down while it's up. Down or refused, nothing breaks: the plugin polls as it always did.
 *
 * <p>{@link #scope} is the whole interface. A new scope (another board or team) re-tickets, since the
 * ticket is what decides what this client hears; null closes it.</p>
 */
@Slf4j
@RequiredArgsConstructor
final class PushSocket extends WebSocketListener {
	static final long FIRST_RETRY_MS = 2_000;
	static final long MAX_RETRY_MS = 5 * 60_000;
	/** Close code for "ticket expired": reconnect at once with a fresh one. */
	static final int TICKET_EXPIRED = 4001;

	final BingoApiClient api;
	final ScheduledExecutorService executor;
	final Gson gson;
	final Consumer<JsonObject> onMessage;

	String scope;
    static String soulrendScope(String token, String character) {
        return "sr:" + DiskFiles.fingerprint(token) + ":" + character;
    }
	volatile WebSocket socket;
	ScheduledFuture<?> pending;
	int failures;
	volatile boolean live;
	/** Up and hearing changes, so polls may slow down. */
	boolean live() {
		return live;
	}

	/** Listen for this board-and-team, or stop listening (null). Same scope again is a no-op. */
	synchronized void scope(String next) {
		if (Objects.equals(next, scope)) return;
		scope = next;
		failures = 0;
		close();
		if (next != null) retryIn(0);
	}

	void close() {
		live = false;
		if (pending != null) {
			pending.cancel(false);
			pending = null;
		}
		if (socket != null) {
			socket.close(1000, null);
			socket = null;
		}
	}

	synchronized void retryIn(long ms) {
		if (scope == null || pending != null) return;
		try {
			pending = executor.schedule(this::connect, ms, TimeUnit.MILLISECONDS);
		} catch (RejectedExecutionException e) {
			// shutting down
		}
	}

	void connect() {
		String s;
		synchronized (this) {
			pending = null;
			s = scope;
		}
        if (s == null) return;
        if (s.startsWith("sr:")) {
            synchronized (this) {
                if (!Objects.equals(scope, s) || socket != null) return;
                socket = api.openSoulrendPush(s, this);
                if (socket == null) retryIn(backoff());
            }
            return;
        }
		var feed = s != null && s.contains(":f");
		// A blocking HTTP call: on OkHttp's pool, not the one executor thread every push and flush shares
		// (a hung site would stall all of it for the read timeout, on every retry).
		try {
			api.interactiveExecutor().execute(() -> withTicket(s, api.fetchPushTicket(feed)));
		} catch (RejectedExecutionException e) {
			// shutting down
		}
	}

	/** A ticket asked for scope {@code s}: dropped if the scope moved meanwhile (its own fetch is on the way). */
	void withTicket(String s, BingoApiClient.PushTicket ticket) {
		synchronized (this) {
			if (scope == null || socket != null || !scope.equals(s)) return;
			if (ticket == null || ticket.url == null || ticket.ticket == null) {
				retryIn(backoff());
				return;
			}
			socket = api.openPush(ticket, this);
		}
	}

	public synchronized void onMessage(WebSocket ws, String text) {
		JsonObject m;
		try {
			m = gson.fromJson(text, JsonObject.class);
		} catch (RuntimeException e) {
			return;
		}
        if (m == null || ws != socket || !m.has("t") || !m.get("t").isJsonPrimitive()
            || !m.getAsJsonPrimitive("t").isString()) return;
        String kind = m.get("t").getAsString();
        if (scope != null && scope.startsWith("sr:")
            && (!("hello".equals(kind) || "invalidate".equals(kind)) || m.size() != 1)) return;
		if ("hello".equals(kind)) {
			// Connected; the site sends our team's view straight after.
			synchronized (this) {
				failures = 0;
			}
			live = true;
		}
        if (scope != null && scope.startsWith("sr:") && !live) return;
		onMessage.accept(m);
	}

	public void onClosing(WebSocket ws, int code, String reason) {
		ws.close(1000, null);
		dropped(ws, code == TICKET_EXPIRED);
	}

	public void onFailure(WebSocket ws, Throwable t, Response response) {
		dropped(ws, false);
	}

	/** Call with the monitor held. */
	long backoff() {
		return RetryPolicy.backoffMs(++failures, FIRST_RETRY_MS, MAX_RETRY_MS, Math.random());
	}

	synchronized void dropped(WebSocket ws, boolean ticketExpired) {
		if (ws != socket) return; // an old socket we already replaced or closed
		socket = null;
		live = false;
		// An expired ticket reconnects at once, the first time; a site that keeps saying so gets the backoff.
		retryIn(ticketExpired && failures++ == 0 ? 0 : backoff());
	}
}
