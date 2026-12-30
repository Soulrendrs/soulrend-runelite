package com.soulrend;

import java.awt.image.BufferedImage;
import java.util.List;
import net.runelite.client.ui.FontManager;
import org.junit.Test;

import static org.junit.Assert.*;

public class KillReceiptTest {
	private static BingoBannerQueue.Card card(long gp, long best, long leader, boolean verified, BudgetPilotController.Charge... charges) {
		return KillReceipt.card(1, new BudgetPilotController.KillResult("Cheap December", "Vorkath", gp, best, leader, verified, List.of(charges)), () -> { });
	}

	private static BudgetPilotController.Charge charge(String name, int quantity, long gp) {
		return new BudgetPilotController.Charge(11212, name, new long[]{quantity, gp});
	}

	@Test public void saysWhatItCostAndHowItCompares() {
		var card = card(1_234_567, 1_300_000, 900_000, false, charge("Dragon arrow", 412, 824_000), charge("Shark", 2, 1_600));
		assertEquals("New personal best!", BingoCompletionCard.heading(card));
		assertEquals("1,234,567 gp, Vorkath", card.objective);
		assertEquals("Most expensive: Dragon arrow x 412, 824,000 gp", card.detail);
		assertEquals("65,433 gp under your best. Staff still check it.", card.note);
		assertEquals(11212, card.itemId);
		var image = new BufferedImage(BingoCompletionCard.WIDTH, BingoCompletionCard.HEIGHT, BufferedImage.TYPE_INT_ARGB);
		var g = image.createGraphics();
		g.setFont(FontManager.getRunescapeSmallFont());
		for (String line : new String[]{card.detail, card.note})
			assertTrue(line, g.getFontMetrics().stringWidth(line) <= BingoCompletionCard.WIDTH - 31);
		BingoCompletionCard.paint(g, card, 2000, false);
		g.dispose();
	}

	@Test public void theHeadingIsTheBestNews() {
		assertEquals("Cheapest kill of the event!", card(5, 10, 6, true).heading);
		assertEquals("Your first kill!", card(5, -1, -1, true).heading);
		assertEquals("Kill counted", card(12, 10, 6, true).heading);
		assertEquals("2 gp over your best.", card(12, 10, 6, true).note);
		assertEquals("", card(5, -1, -1, true).note);
		assertEquals("Nothing was used up", card(0, 10, 0, true).detail);
	}
}
