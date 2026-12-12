package com.soulrend;

/** The Soulrend site the plugin talks to. Production by default; Staging only for testing. */
public enum SoulrendServer {
	PRODUCTION("Production", BingoApiClient.CANONICAL_SITE),
	STAGING("Staging", BingoApiClient.STAGING_SITE);

	final String label;
	final String url;

	SoulrendServer(String label, String url) {
		this.label = label;
		this.url = url;
	}

	@Override
	public String toString() {
		return label;
	}
}
