package com.soulrend;

import com.google.gson.Gson;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class EventPrizeTest {
    private static String prize(String json) {
        return new Gson().fromJson(json, BingoApiClient.EventSummary.class).prizeText();
    }

    @Test
    public void showsGpOrClanPoints() {
        assertEquals(java.text.NumberFormat.getIntegerInstance().format(400_000_000) + " GP",
            prize("{\"prize_pool_gp\":400000000}"));
        assertEquals("20,000 clan points", prize("{\"prize_pool_gp\":null,\"prize\":\"20,000 clan points\"}"));
        assertEquals("", prize("{\"prize_pool_gp\":null}"));
    }
}
