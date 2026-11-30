package com.soulrend;
import org.junit.Test;
import static org.junit.Assert.*;
public class DuplicateHintsTest {
    @Test public void onlyOneRecentSourceAndIdentityCanSuggestAName() {
        var h = new DuplicateHints();
        h.npc("Reader", "token-a", 5, "Vorkath");
        assertEquals("Vorki", h.infer("Reader", "token-a", 6, true));
        h.skill("Reader", "token-a", 6, "Mining");
        assertNull(h.infer("Reader", "token-a", 6, true));
        assertNull(h.infer("Reader", "token-a", 15, true));
        h.npc("Reader", "token-a", 16, "Goblin");
        assertEquals("goblin Champion's scroll", h.infer("Reader", "token-a", 17, false));
        assertNull(h.infer("Reader", "token-b", 17, false));
        h.npc("Reader", "token-b", 18, "Imp");
        h.npc("Reader", "token-b", 18, "Goblin");
        assertNull(h.infer("Reader", "token-b", 18, false));
    }
}
