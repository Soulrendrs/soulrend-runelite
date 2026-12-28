package com.soulrend;

import java.util.Objects;

/**
 * Who an event recorder signed in as. Every request checks it again, so nothing recorded for
 * one character or account can be sent as another.
 */
final class SignedInIdentity {
	private final BingoApiClient api;
	final String token, character;
	private final String accountHash;

	SignedInIdentity(BingoApiClient api) {
		this.api = Objects.requireNonNull(api);
		token = api.playerToken;
		character = api.getCurrentRsn();
		accountHash = api.getAccountHash();
	}

	/** Same token and an unpaused account. */
	boolean signedIn() {
		return token != null && !token.isBlank() && token.equals(api.playerToken) && !api.isAccountPaused();
	}

	/** Signed in and still on the character this started with. */
	boolean current() {
		return signedIn() && BingoApiClient.site().equals(api.getApiUrl())
			&& character != null && !character.isBlank() && character.length() <= 12
			&& Rsn.same(character, api.getCurrentRsn())
			&& accountHash != null && !accountHash.isBlank() && accountHash.equals(api.getAccountHash());
	}
}
