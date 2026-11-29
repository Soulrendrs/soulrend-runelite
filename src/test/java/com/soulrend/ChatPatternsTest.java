package com.soulrend;

import com.google.gson.Gson;
import java.util.Map;
import java.util.regex.Matcher;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ChatPatternsTest
{
	@BeforeClass
	public static void load()
	{
		ChatPatterns.loadDefaults(new Gson());
	}

	/** Every default matches its own sample lines with the captures the catalog promises. */
	@Test
	public void catalogSamplesMatchTheirDefaults()
	{
		Map<String, ChatPatterns.Entry> all = ChatPatterns.entries();
		assertTrue(all.size() >= 24);
		for (ChatPatterns.Entry e : all.values())
		{
			assertFalse(e.key + " has no samples", e.samples == null || e.samples.isEmpty());
			for (ChatPatterns.Sample s : e.samples)
			{
				Matcher m = ChatPatterns.get(e.key).matcher(s.line);
				boolean hit = "full".equals(e.match) ? m.matches() : m.find();
				assertTrue(e.key + " misses: " + s.line, hit);
				for (Map.Entry<String, String> x : s.expect.entrySet())
				{
					assertEquals(e.key + " group " + x.getKey(), x.getValue(), m.group(x.getKey()));
				}
				if (e.hint != null)
				{
					assertTrue(e.key + " hint absent: " + s.line, s.line.contains(e.hint));
				}
			}
		}
	}

	@Test
	public void retiredAndUnrecognizedKeysNeverMatch() {
		for (String key : new String[]{"lms.victory", "diary.complete", "unknown"}) {
			assertFalse(ChatPatterns.entries().containsKey(key));
			assertNull(ChatPatterns.find(key, "You are victorious!"));
			assertFalse(ChatPatterns.mayMatch(key, "You are victorious!"));
		}
	}

	@Test
	public void bundledHintsAndRealWordingAreRequired() {
		assertFalse(ChatPatterns.mayMatch("drop.personal", "Nisbro got loot: Twisted bow (Olm)"));
		assertNull(ChatPatterns.find("kc.count", "Your Vorkath tally is now 5"));
		assertNotNull(ChatPatterns.find("kc.count", "Your Vorkath kill count is: 5."));
	}

	@Test
	public void fullMatchesOnlyTheWholeLine()
	{
		assertNotNull(ChatPatterns.full("drop.personal", "Nisbro received a drop: Elder venator fang (Maggot King)"));
		assertNull(ChatPatterns.full("drop.personal", "Nisbro received a drop: Elder venator fang (50,000,000 coins) from Maggot King."));
	}

}
