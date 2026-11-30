package com.soulrend;

import lombok.RequiredArgsConstructor;
import com.google.gson.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;

/** Fixed first-party invalidation socket; HTTP remains authoritative. */
@Slf4j
@RequiredArgsConstructor
final class PushSocket extends WebSocketListener {
	static final int MAX_MESSAGE_CHARS = 256;
	static final long FIRST_RETRY_MS = 2_000;
	static final long MAX_RETRY_MS = 5 * 60_000;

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
		if (next != null && !next.startsWith("sr:")) throw new IllegalArgumentException("Invalid live scope");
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

	synchronized void connect() {
		pending = null;
		if (scope == null || socket != null) return;
		socket = api.openSoulrendPush(scope, this);
		if (socket == null) retryIn(backoff());
	}

	public synchronized void onMessage(WebSocket ws, String text) {
		if (ws != socket || text == null || text.length() > MAX_MESSAGE_CHARS) return;
		JsonObject m;
		try {
			m = gson.fromJson(text, JsonObject.class);
		} catch (RuntimeException e) {
			return;
		}
        if (m == null || ws != socket || !m.has("t") || !m.get("t").isJsonPrimitive()
            || !m.getAsJsonPrimitive("t").isString()) return;
        String kind = m.get("t").getAsString();
        if (!("hello".equals(kind) || "invalidate".equals(kind)) || m.size() != 1) return;
		if ("hello".equals(kind)) {
			// Connected; the site sends our team's view straight after.
			synchronized (this) {
				failures = 0;
			}
			live = true;
		}
        if (!live) return;
		onMessage.accept(m);
	}

	public void onClosing(WebSocket ws, int code, String reason) {
		ws.close(1000, null);
		dropped(ws);
	}

	public void onFailure(WebSocket ws, Throwable t, Response response) {
		dropped(ws);
	}

	/** Call with the monitor held. */
	long backoff() {
		return RetryPolicy.backoffMs(++failures, FIRST_RETRY_MS, MAX_RETRY_MS, Math.random());
	}

	synchronized void dropped(WebSocket ws) {
		if (ws != socket) return; // an old socket we already replaced or closed
		socket = null;
		live = false;
		retryIn(backoff());
	}
}
