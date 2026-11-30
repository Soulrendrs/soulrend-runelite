package com.soulrend;

import com.google.gson.Gson;
import okhttp3.OkHttpClient;
import org.junit.Test;

public class SidebarActionsTest
{
	private static SoulrendSidebarDataSource source()
	{
		return new SoulrendSidebarDataSource(() -> new PluginConfigResponse(),
			new BingoApiClient(new Gson(), new OkHttpClient()));
	}

	@Test
	public void bannerSoundCallsAreSafeWithoutAPlugin()
	{
		SoulrendSidebarDataSource ds = source();
		for (var cue : BannerSoundService.BingoCue.values()) ds.previewBingoCue(cue);
	}
}
