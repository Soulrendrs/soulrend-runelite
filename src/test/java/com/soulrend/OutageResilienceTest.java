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

}
