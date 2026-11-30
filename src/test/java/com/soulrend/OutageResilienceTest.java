package com.soulrend;

import com.google.gson.Gson;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * What keeps a 1–10 minute site outage from losing notifications, counts and moments, and from
 * turning every queued thing into a request every few seconds: the retry classification, the backoff
 * schedule, the outbox's bounds, and the stash merge.
 */
public class OutageResilienceTest
{
	private ScheduledExecutorService scheduler;
	private ExecutorService pool;

	@Before
	public void setUp()
	{
		scheduler = Executors.newSingleThreadScheduledExecutor();
		pool = Executors.newSingleThreadExecutor();
	}

	@After
	public void tearDown()
	{
		scheduler.shutdownNow();
		pool.shutdownNow();
	}

	// ── RetryPolicy ───────────────────────────────────────────────────────────────────────────

	@Test
	public void permanentIsA4xxOtherThanAuthTimeoutAndRateLimit()
	{
		assertTrue(RetryPolicy.isPermanent(400));
		assertTrue(RetryPolicy.isPermanent(403));
		assertTrue(RetryPolicy.isPermanent(404));
		assertTrue(RetryPolicy.isPermanent(422));
		assertFalse("401 before X-RSN is stamped clears on its own", RetryPolicy.isPermanent(401));
		assertFalse(RetryPolicy.isPermanent(408));
		assertFalse(RetryPolicy.isPermanent(429));
		assertFalse(RetryPolicy.isPermanent(500));
		assertFalse(RetryPolicy.isPermanent(503));
		assertFalse(RetryPolicy.isPermanent(200));
	}

	@Test
	public void backoffDoublesToTheCap()
	{
		// jitter 0.5 = no spread
		assertEquals(0, RetryPolicy.backoffMs(0, 15_000, 300_000, 0.5));
		assertEquals(15_000, RetryPolicy.backoffMs(1, 15_000, 300_000, 0.5));
		assertEquals(30_000, RetryPolicy.backoffMs(2, 15_000, 300_000, 0.5));
		assertEquals(60_000, RetryPolicy.backoffMs(3, 15_000, 300_000, 0.5));
		assertEquals(240_000, RetryPolicy.backoffMs(5, 15_000, 300_000, 0.5));
		assertEquals(300_000, RetryPolicy.backoffMs(6, 15_000, 300_000, 0.5));
		assertEquals(300_000, RetryPolicy.backoffMs(500, 15_000, 300_000, 0.5));
	}

	@Test
	public void jitterSpreadsTwentyPercentAndNeverPassesTheCap()
	{
		assertEquals(12_000, RetryPolicy.backoffMs(1, 15_000, 300_000, 0));
		assertEquals(18_000, RetryPolicy.backoffMs(1, 15_000, 300_000, 1));
		assertEquals(300_000, RetryPolicy.backoffMs(9, 15_000, 300_000, 1));
		assertEquals(240_000, RetryPolicy.backoffMs(9, 15_000, 300_000, 0));
	}

	@Test
	public void syncBackoffTakesItsOwnSchedule()
	{
		SyncBackoff b = new SyncBackoff(30_000, 300_000, () -> 0.5);
		assertTrue(b.ready(0));
		b.onFailure(0);
		assertFalse(b.ready(29_999));
		assertTrue(b.ready(30_000));
		for (int i = 0; i < 10; i++)
		{
			b.onFailure(0);
		}
		assertTrue("capped at five minutes", b.ready(300_000));
		b.reset();
		assertTrue(b.ready(0));
	}

	// ── CoalescedPush ─────────────────────────────────────────────────────────────────────────

	@Test
	public void coalescedRetryStartsAtTheSettleDelayAndCapsAtFiveMinutes()
	{
		assertEquals(15_000, CoalescedPush.retryDelayMs(1, 15_000, 0.5));
		assertEquals(30_000, CoalescedPush.retryDelayMs(2, 15_000, 0.5));
		assertEquals(CoalescedPush.RETRY_CAP_MS, CoalescedPush.retryDelayMs(20, 15_000, 0.5));
	}

	@Test
	public void aPermanentRefusalDropsTheBatchInsteadOfRetryingForever()
	{
		AtomicInteger sends = new AtomicInteger();
		CoalescedPush push = new CoalescedPush("KC", 60_000, false, () -> scheduler, () -> true, b ->
		{
			sends.incrementAndGet();
			throw new BingoApiClient.PermanentSubmissionException("KC push failed: HTTP 403", 403);
		}, () -> { });
		push.queue("Vorkath", 10);
		push.flush();
		assertEquals(1, sends.get());
		assertTrue("dropped, not requeued", push.snapshot().isEmpty());
	}

	@Test
	public void aTransientFailureKeepsTheLargerValue()
	{
		CoalescedPush push = new CoalescedPush("XP", 60_000, false, () -> scheduler, () -> true, b ->
		{
			throw new IOException("Skill XP push failed: HTTP 401 — X-RSN");
		}, () -> { });
		push.queue("mining", 100);
		push.flush();
		assertEquals(Integer.valueOf(100), push.snapshot().get("mining"));
		push.reset();
	}

	@Test
	public void restoreMergesMaxPerKey()
	{
		CoalescedPush push = new CoalescedPush("KC", 60_000, false, () -> scheduler, () -> true, b -> { }, () -> { });
		push.queue("Zulrah", 50);
		Map<String, Integer> saved = new HashMap<>();
		saved.put("Zulrah", 40);
		saved.put("Vorkath", 7);
		push.restore(saved);
		assertEquals(Integer.valueOf(50), push.snapshot().get("Zulrah"));
		assertEquals(Integer.valueOf(7), push.snapshot().get("Vorkath"));
		push.reset();
	}

	// ── Moments + PushStash ───────────────────────────────────────────────────────────────────

	@Test
	public void restoredMomentsSkipOldOnesAndYieldToNewerSightings()
	{
		SoulrendMoments moments = new SoulrendMoments();
		long now = 10L * PushStash.MAX_AGE_MS;
		SoulrendMoments.Moment queued = new SoulrendMoments.Moment("pet", null, "Vorki", 1, null, "Vorkath", "npc", 50, now, "k1");
		moments.record(queued);
		SoulrendMoments.Moment stale = new SoulrendMoments.Moment("drop", 1, "x", 1, null, null, null, null, now - PushStash.MAX_AGE_MS - 1, "old");
		SoulrendMoments.Moment sameKey = new SoulrendMoments.Moment("pet", null, null, 1, null, null, null, null, now - 5, "k1");
		SoulrendMoments.Moment fresh = new SoulrendMoments.Moment("death", null, null, 1, null, "Zulrah", "npc", null, now - 5, "k2");
		moments.restore(Arrays.asList(stale, sameKey, fresh), now, PushStash.MAX_AGE_MS);
		List<SoulrendMoments.Moment> all = moments.snapshot();
		assertEquals(2, all.size());
		assertEquals("Vorki", all.stream().filter(m -> m.key.equals("k1")).findFirst().get().itemName);
	}

	@Test
	public void stashKeysByHashThenNameAndNeverByNothing()
	{
		assertNull(PushStash.keyFor(null, null));
		assertNull(PushStash.keyFor("  ", ""));
		assertEquals(PushStash.keyFor("Zezima", null), PushStash.keyFor("zezima ", null));
		assertFalse(PushStash.keyFor("Zezima", "123").equals(PushStash.keyFor("Zezima", null)));
		assertEquals(16, PushStash.keyFor(null, "123").length());
	}

	@Test
	public void stashMergeKeepsTheLargerCountAndEveryMoment()
	{
		PushStash.Data a = new PushStash.Data();
		a.savedAt = 1;
		a.kc.put("Zulrah", 10);
		a.moments.add(new SoulrendMoments.Moment("pet", null, null, 1, null, null, null, null, 1, "k1"));
		PushStash.Data b = new PushStash.Data();
		b.savedAt = 2;
		b.kc.put("Zulrah", 12);
		b.xp.put("mining", 5);
		b.moments.add(new SoulrendMoments.Moment("death", null, null, 1, null, null, null, null, 2, "k2"));
		PushStash.Data m = PushStash.merge(a, b);
		assertEquals(2, m.savedAt);
		assertEquals(Integer.valueOf(12), m.kc.get("Zulrah"));
		assertEquals(Integer.valueOf(5), m.xp.get("mining"));
		assertEquals(2, m.moments.size());
		assertEquals("k2", m.moments.get(1).key);
	}

	@org.junit.Test
	public void stashMergeWithNothingNewKeepsTheOlder()
	{
		PushStash.Data older = new PushStash.Data();
		older.savedAt = 5;
		org.junit.Assert.assertSame(older, PushStash.merge(older, null));
		org.junit.Assert.assertNull(PushStash.merge(null, null));
	}
}
