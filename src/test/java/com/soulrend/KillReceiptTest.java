package com.soulrend;

import java.awt.image.BufferedImage;
import java.util.stream.Collectors;
import org.junit.Test;

import static org.junit.Assert.*;

public class KillReceiptTest {
	private static BingoBannerQueue.Card card(long gp, long best, long leader, boolean verified) {
		return KillReceipt.card(1, new BudgetPilotController.KillResult("Cheap December", "Vorkath", gp, best, leader, verified), () -> { });
	}

	private static String badges(BingoBannerQueue.Card card) {
		return card.badges.stream().map(badge -> badge.text).collect(Collectors.joining("|"));
	}

	@Test public void saysWhatItCostAndHowItCompares() {
		var card = card(1_234_567, 1_300_000, 900_000, false);
		assertEquals("New personal best!", BingoCompletionCard.heading(card));
		assertEquals("1,234,567 gp", card.objective);
		assertEquals("Soulrend Lower the Better", card.source());
		assertEquals("", card.detail);
		assertEquals("65,433 gp cheaper|Staff check", badges(card));
		var image = new BufferedImage(BingoCompletionCard.WIDTH, 160, BufferedImage.TYPE_INT_ARGB);
		var g = image.createGraphics();
		assertTrue(BingoCompletionCard.height(g, card) <= 130);
		BingoCompletionCard.paint(g, card, 2000, false);
		g.dispose();
	}

	@Test public void showsTheBossOfTheWebsite() {
		assertEquals("/runescape-assets/metric-icon/vorkath/", card(5, -1, -1, true).iconPath);
		assertEquals("/runescape-assets/metric-icon/kril_tsutsaroth/", KillReceipt.bossIcon("K'ril Tsutsaroth"));
		assertEquals("/runescape-assets/metric-icon/tztok_jad/", KillReceipt.bossIcon("TzTok-Jad"));
		assertTrue(BingoApiClient.isBingoIconPath(KillReceipt.bossIcon("Phosani's Nightmare")));
	}

	@Test public void picturesOfTheWebsiteStayTransparent() {
		var picture = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
		assertEquals(0, BingoApiClient.fit(picture, 32, 32).getRGB(5, 5) >>> 24);
	}

	@Test public void theHeadingIsTheBestNews() {
		assertEquals("Cheapest kill of the event!", card(5, 10, 6, true).heading);
		assertEquals("Your first kill!", card(5, -1, -1, true).heading);
		assertEquals("New personal best!", card(8, 10, 6, true).heading);
		assertEquals("", badges(card(5, -1, -1, true)));
	}
}
