package com.soulrend;

import lombok.*;
import java.util.*;
import java.util.function.*;

/**
 * Local account, pinned objective and sound data used by the native bingo sidebar.
 */
@RequiredArgsConstructor
public class SoulrendSidebarDataSource {
	final BingoApiClient apiClient;

	/** The plugin behind the panel's buttons, bound after construction. */
	@Setter volatile SoulrendPlugin plugin;



	/** Run {@code f} on the bound plugin; a no-op when none is bound (tests, a panel driven by hand). */
	void withPlugin(Consumer<SoulrendPlugin> f) {
		var p = plugin;
		if (p != null) f.accept(p);
	}

	/** {@code f} of the bound plugin, or {@code none} when there isn't one. */
	<T> T fromPlugin(Function<SoulrendPlugin, T> f, T none) {
		var p = plugin;
		return p == null ? none : f.apply(p);
	}

	/** The logged-in character's row, or {@code null} to hide it (logged out, not signed in). */
	AccountRow accountRow() {
		return fromPlugin(SoulrendPlugin::accountRow, null);
	}


	/** Run a row action; {@code done} gets a one-line outcome, off the EDT. */
	void accountAction(AccountRow.Action action, Consumer<String> done) {
		withPlugin(p -> p.accountAction(action, done));
	}

	/** Preview one bundled objective sound using the same player-configured volume. */
	void previewBingoCue(BannerSoundService.BingoCue cue) {
		withPlugin(p -> p.bannerSound.previewBingoCue(cue));
	}


	/**
	 * Whether this event's tiles can be pinned as in-game widgets: it is one of the live boards you're
	 * playing, or one still waiting to start (pinned early, it counts down and goes live at the whistle).
	 */
    long queuedEvidenceCount(int event, int tile) {
        return fromPlugin(p -> p.queuedEvidenceCount(event, tile), 0L);
    }

	boolean canTrackTiles(int eventId, boolean preStart) {
		return eventId > 0 && fromPlugin(SoulrendPlugin::supportsTileTracker, false);
	}

	/** Whether the website takes a "gz" for a teammate on this board. */
	boolean canCheer(int eventId) {
		return fromPlugin(p -> p.teamScreen.canCheer(eventId), false);
	}

	/** The tiles pinned over the game on {@code eventId}. */
	List<Integer> pinnedTiles(int eventId) {
		List<Integer> none = Collections.emptyList();
		return eventId > 0 ? fromPlugin(p -> p.tileTracker().pinned(eventId), none) : none;
	}


	void setTileTracked(int eventId, int tileId, boolean on) {
		withPlugin(p -> p.setTrackedTile(eventId, tileId, on));
	}



    List<String> savedProofPaths(int event, String token, String character) {
        return fromPlugin(p -> {
            String consent = p.cfgGet(EvidenceConsent.KEY);
            if (!Objects.equals(token, apiClient.playerToken) || !Rsn.same(character, apiClient.getCurrentRsn())
                    || apiClient.isAccountPaused() || !p.config.automaticEvidence()
                    || !EvidenceConsent.reviewed(token, consent)) return List.of();
            return p.pendingSubmissionStore.savedProofPaths(DiskFiles.fingerprint(token), character, consent, event);
        }, List.of());
    }

    /** Keep healthy live polling conservative; use the normal panel cadence
     * when the authenticated socket is unavailable. */
    boolean liveBingoUpdates() {
        return fromPlugin(p -> p.pushSocket != null && p.pushSocket.live(), false);
    }

	/** The character logged in right now, or null at the login screen. */
	String myRsn() {
		return apiClient.getCurrentRsn();
	}

	/** Read a snapshot of this character's uncredited client observations. */
	java.util.Map<String, Long> sessionGains(String rsn, String token) {
		var p = plugin;
		return p == null ? java.util.Map.of() : p.sessionGains.snapshot(rsn, token);
	}

	// ── The logged-in character: whose it's tracked as, and the way out ──────────────────────────
	//
	// The Account Token names whoever set this RuneLite up, not whoever is playing. Every character
	// links to it by default (the one-click path); siblings and visitors use this row to say "not
	// mine", and to claim back a character that's linked to somebody else.

	/** One line about the logged-in character. */
	@RequiredArgsConstructor
	static final class AccountRow {
		enum State {
			/** Linked to (or linking to) the signed-in Soulrend account. Offers Not my account. */
			TRACKING,
			/** Marked Not my account on this computer; nothing is sent. Offers Track it again. */
			PAUSED,
			/** Claimed by another Soulrend account; nothing tracks for this token. Offers It's mine. */
			OTHER,
		}

		enum Action {
			NOT_MINE,
			TRACK_AGAIN,
			DISPUTE,
		}

		final String rsn;
		final State state;

	}


}
