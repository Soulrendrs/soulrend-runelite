package com.soulrend;

import com.google.gson.*;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.*;
import okio.ByteString;
import org.junit.*;

import static org.junit.Assert.*;

public class PushSocketTest
{
	/** A socket that only remembers whether it was closed. */
	private static final class FakeSocket implements WebSocket
	{
		boolean closed;

		@Override public Request request() { return null; }
		@Override public long queueSize() { return 0; }
		@Override public boolean send(String text) { return true; }
		@Override public boolean send(ByteString bytes) { return true; }
		@Override public boolean close(int code, String reason) { closed = true; return true; }
		@Override public void cancel() { closed = true; }
	}

	private static final class FakeApi extends BingoApiClient {
		final List<FakeSocket> opened = new CopyOnWriteArrayList<>();
		volatile boolean available = true;
		volatile int attempts;

		FakeApi() { super(new Gson(), new OkHttpClient()); }

		@Override WebSocket openSoulrendPush(String scope, WebSocketListener listener) {
			attempts++;
			if (!available) return null;
			FakeSocket socket = new FakeSocket();
			opened.add(socket);
			return socket;
		}
	}

	private ScheduledExecutorService executor;
	private FakeApi api;
	private PushSocket push;
	private final List<JsonObject> heard = new CopyOnWriteArrayList<>();

	@Before
	public void setUp()
	{
		executor = Executors.newSingleThreadScheduledExecutor();
		api = new FakeApi();
		push = new PushSocket(api, executor, new Gson(), heard::add);
	}

	@After
	public void tearDown()
	{
		executor.shutdownNow();
	}

	private void settle() throws Exception
	{
		executor.submit(() -> { }).get(2, TimeUnit.SECONDS);
	}


    @Test
    public void nativeSocketAcceptsOnlyInvalidations() throws Exception {
        push.scope("sr:session:character");
        settle();
        assertEquals(1, api.opened.size());
        FakeSocket first = api.opened.get(0);
        push.onMessage(first, "{\"t\":\"invalidate\"}");
        assertTrue(heard.isEmpty());
        push.onMessage(first, " ".repeat(PushSocket.MAX_MESSAGE_CHARS) + "{\"t\":\"hello\"}");
        assertFalse(push.live());
        push.onMessage(first, "{\"t\":\"hello\"}");
        push.onMessage(first, "{\"t\":\"feed\"}");
        push.onMessage(first, "{\"t\":\"invalidate\",\"team\":99}");
        push.onMessage(first, "{\"t\":\"invalidate\"}");
        assertEquals(2, heard.size());
        push.scope("sr:other:character");
        settle();
        assertTrue(first.closed);
        push.onMessage(first, "{\"t\":\"invalidate\"}");
        assertEquals(2, heard.size());
    }

	@Test(expected = IllegalArgumentException.class)
	public void legacyScopeIsRejected() {
		push.scope("5:2:f");
	}

	@Test
	public void sameScopeIsANoOpAndANewOneReconnects() throws Exception
	{
		push.scope("sr:session:character");
		push.scope("sr:session:character");
		settle();
		assertEquals(1, api.opened.size());

		push.scope("sr:other:character");
		settle();
		assertTrue("the old board's socket is closed", api.opened.get(0).closed);
		assertEquals(2, api.opened.size());
	}

	@Test
	public void closedSocketBacksOff() throws Exception {
		push.scope("sr:session:character");
		settle();
		FakeSocket first = api.opened.get(0);
		push.onMessage(first, "{\"t\":\"hello\"}");
		push.onClosing(first, 4001, "closed");
		assertFalse(push.live());
		settle();
		assertEquals(1, api.attempts);
		assertNotNull(push.pending);
	}

	@Test
	public void stoppingClosesAndNeverReconnects() throws Exception
	{
		push.scope("sr:session:character");
		settle();
		push.onMessage(api.opened.get(0), "{\"t\":\"hello\"}");

		push.scope(null);
		assertTrue(api.opened.get(0).closed);
		assertFalse(push.live());
		push.onFailure(api.opened.get(0), new java.io.IOException("gone"), null);
		settle();
		assertEquals(1, api.opened.size());
	}

	@Test
	public void unavailableSocketBacksOffInsteadOfSpinning() throws Exception
	{
		api.available = false;
		push.scope("sr:session:character");
		settle();
		settle();
		assertEquals("one ask, then a wait of seconds", 1, api.attempts);
		assertTrue(api.opened.isEmpty());
	}

	@Test
	public void aReplacedSocketIsIgnored() throws Exception
	{
		push.scope("sr:session:character");
		settle();
		FakeSocket old = api.opened.get(0);
		push.scope("sr:other:character");
		settle();

		push.onMessage(old, "{\"t\":\"hello\"}");
		assertFalse(push.live());
		assertTrue(heard.isEmpty());
		push.onFailure(old, new java.io.IOException("late"), null);
		settle();
		assertEquals("a late failure of the old socket doesn't reconnect", 2, api.opened.size());
	}
}
