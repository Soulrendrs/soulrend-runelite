package com.soulrend;

import com.google.gson.Gson;
import okhttp3.OkHttpClient;
import org.junit.Test;

public class SidebarActionsTest {
    @Test
    public void bannerSoundCallsAreSafeWithoutAPlugin() {
        var ds = new SoulrendSidebarDataSource(new BingoApiClient(new Gson(), new OkHttpClient()));
        for (var cue : BannerSoundService.BingoCue.values()) ds.previewBingoCue(cue);
    }
}
