package com.soulrend;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

/** Native pins from distinct events are stored independently. */
public class MultiBoardTest {
    @Test
    public void pinsFromTwoBoardsSitSideBySide() {
        TileTracker.Widget a = new TileTracker.Widget(0, 11, (id, site) -> site);
        a.event = 1;
        TileTracker.Widget b = new TileTracker.Widget(1, 22, (id, site) -> site);
        b.event = 2;
        String saved = TileTracker.format(Arrays.asList(a, b));
        assertEquals("1:11;2:22", saved);
        Map<Integer, Integer> back = new LinkedHashMap<>();
        back.put(11, 1);
        back.put(22, 2);
        assertEquals(back, TileTracker.parse(saved));
        Map<Integer, Integer> old = new LinkedHashMap<>();
        old.put(3, 5);
        old.put(4, 5);
        assertEquals(old, TileTracker.parse("5:3,4"));
    }
}
