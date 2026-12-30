package com.soulrend;

import com.google.gson.Gson;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

import static org.junit.Assert.*;

public class EventStartAnnouncerTest {
    private static BingoApiClient.EventList list(String json) {
        return new Gson().fromJson(json, BingoApiClient.EventList.class);
    }

    private static EventStartAnnouncer announcer(Map<String, String> saved) {
        return new EventStartAnnouncer(new SoulrendPlugin() {
            @Override String cfgGet(String key) { return saved.get(key); }
            @Override void cfgSet(String key, String value) { saved.put(key, value); }
        });
    }

    @Test public void everyEventTypeIsAnnouncedFromTheSameList() {
        var rows = EventStartAnnouncer.starts(list("{\"events\":[],\"starts\":["
            + "{\"type\":\"classic_bingo\",\"id\":4,\"name\":\"Winter bingo\",\"start_at_epoch\":100,\"started\":true},"
            + "{\"type\":\"lower_the_better\",\"id\":4,\"name\":\"Sire race\",\"start_at_epoch\":100,\"started\":true},"
            + "{\"type\":\"something_new\",\"id\":1,\"name\":\"Later type\",\"start_at_epoch\":200,\"started\":false},"
            + "null,{\"type\":\"<b>\",\"id\":1,\"name\":\"Bad\"},{\"type\":\"prop_hunt\",\"id\":0,\"name\":\"Bad\"}]}"), "Main");
        assertEquals(3, rows.size());
        assertEquals("Soulrend | Classic Bingo", EventStartAnnouncer.card(rows.get(0), () -> {}).source);
        assertEquals("Soulrend | Lower the Better", EventStartAnnouncer.card(rows.get(1), () -> {}).source);
        assertEquals("Soulrend", EventStartAnnouncer.card(rows.get(2), () -> {}).source);
        var card = EventStartAnnouncer.card(rows.get(1), () -> {});
        assertTrue(card.started());
        assertEquals("THE EVENT HAS STARTED!", BingoCompletionCard.heading(card));
        assertNotEquals("same number, other type", card.key, EventStartAnnouncer.card(rows.get(0), () -> {}).key);
    }

    @Test public void anOlderWebsiteStillAnnouncesTheCharactersBingo() {
        var rows = EventStartAnnouncer.starts(list("{\"events\":["
            + "{\"id\":4,\"name\":\"Mine\",\"just_started\":true,\"characters\":[\"Main\"]},"
            + "{\"id\":5,\"name\":\"My alt's\",\"just_started\":true,\"characters\":[\"Alt\"]},"
            + "{\"id\":6,\"name\":\"Older\",\"characters\":[\"Main\"]}]}"), "main");
        assertEquals(1, rows.size());
        assertEquals("Mine", rows.get(0).name);
        assertTrue(rows.get(0).started);
    }

    @Test public void aStartIsShownOncePerCharacterEvenAfterARestart() {
        var config = new HashMap<String, String>();
        var row = EventStartAnnouncer.starts(list("{\"starts\":[{\"type\":\"hide_seek\",\"id\":4,\"name\":\"Seek\","
            + "\"start_at_epoch\":100,\"started\":true}]}"), "Main").get(0);
        assertTrue(announcer(config).claim(row, "Main"));
        assertFalse(announcer(config).claim(row, "main"));
        assertTrue(announcer(config).claim(row, "Alt"));
        row.start_at_epoch = 900; // moved to another day
        assertTrue(announcer(config).claim(row, "Main"));
        for (int id = 10; id < 80; id++) {
            row.id = id;
            assertTrue(announcer(config).claim(row, "Main"));
        }
        assertEquals("the memory stays small", 30, config.get(EventStartAnnouncer.MEMORY_KEY).split("\n").length);
        assertFalse(announcer(config).claim(row, "Main"));
        assertTrue(SoulrendPlugin.isInternalStateKey(EventStartAnnouncer.MEMORY_KEY));
    }

    @Test public void itLooksAgainAtTheStartAndStopsWhenTheStartIsReallyLate() {
        assertEquals(5_000L, EventStartAnnouncer.nextLook(5_000L, 1_000L));
        assertEquals(15_000L, EventStartAnnouncer.nextLook(5_000L, 10_000L));
        assertEquals(0L, EventStartAnnouncer.nextLook(5_000L, 65_000L));
    }
}
