package com.soulrend;

import java.util.List;
import org.junit.Test;

import static org.junit.Assert.*;

public class KillReceiptChatTest {
	private static String chat(long gp, long best, long leader, boolean verified) {
		return KillReceipt.chat(new BudgetPilotController.KillResult("Event", "Zulrah", gp, best, leader, verified, List.of()));
	}

	@Test public void theChatboxSaysWhatTheKillSoundMeans() {
		assertEquals("Your first kill! 41,250 gp, Zulrah.", chat(41_250, -1, -1, true));
		assertEquals("New personal best! 41,250 gp, Zulrah. 8,750 gp under your best.", chat(41_250, 50_000, -1, true));
		assertEquals("New personal best! 45,000 gp, Zulrah. 5,000 gp under your best. Staff still check it.", chat(45_000, 50_000, 40_000, false));
		assertTrue(chat(30_000, 50_000, 40_000, true).startsWith("Cheapest kill of the event! 30,000 gp, Zulrah."));
	}
}
