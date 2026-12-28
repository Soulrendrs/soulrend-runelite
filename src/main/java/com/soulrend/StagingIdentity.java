package com.soulrend;

import java.util.Objects;

/**
 * Who a staging-only recorder signed in as. Every request checks it again, so nothing recorded for
 * one character or account can be sent as another.
 */
final class StagingIdentity {
	private final BingoApiClient api;
	final String token, character;
	private final String accountHash;

	StagingIdentity(BingoApiClient api) {
		this.api = Objects.requireNonNull(api);
		token = api.playerToken;
		character = api.getCurrentRsn();
		accountHash = api.getAccountHash();
	}

	/** Same token, staging origin and an unpaused account. */
	boolean signedIn() {
		return BingoApiClient.STAGING_SITE.equals(BingoApiClient.site())
			&& token != null && !token.isBlank() && token.equals(api.playerToken) && !api.isAccountPaused();
	}

	/** Signed in and still on the character this started with. */
	boolean current() {
		return signedIn() && BingoApiClient.STAGING_SITE.equals(api.getApiUrl())
			&& character != null && !character.isBlank() && character.length() <= 12
			&& Rsn.same(character, api.getCurrentRsn())
			&& accountHash != null && !accountHash.isBlank() && accountHash.equals(api.getAccountHash());
	}
}
