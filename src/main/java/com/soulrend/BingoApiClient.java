package com.soulrend;

import static java.util.Collections.*;
import lombok.*;
import com.google.gson.*;
import javax.inject.*;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import javax.swing.*;

@Slf4j
@Singleton

public class BingoApiClient {
	static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
	static final MediaType PNG = MediaType.parse("image/png");
	static final MediaType JPEG = MediaType.parse("image/jpeg");

	/** JPEG by its first bytes (proofs are JPEG; older pending files and notifications are PNG). */
	static boolean isJpeg(byte[] b) {
		return b != null && b.length > 2 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8;
	}

	final Gson gson;
	// Package-private so tests can drive a request through the pause gate (AccountOptOutTest).
	final OkHttpClient httpClient;
	volatile String apiUrl;
	volatile String playerToken;
	// In-game RSN of the locally logged-in account; requests name it as their `character`. Null when logged out.
	@Getter volatile String currentRsn;
	// Stable Jagex account hash (client.getAccountHash()) of the locally logged-in account.
	// Never sent: it only tells this client whether the same account is still logged in. Null when logged out.
	@Getter volatile String accountHash;
	// A local character opt-out blocks authenticated tracking, except explicit device revocation.
	@Setter @Getter volatile boolean accountPaused;

	okhttp3.Interceptor pauseGate() {
		return chain -> {
			var r = chain.request();
			if (accountPaused && r.header("Authorization") != null && !isDeviceRevocation(r)) throw new IOException("Soulrend is off for this account on this computer (Not my account).");
			return chain.proceed(r);
		};
	}

	static boolean isDeviceRevocation(Request r) {
		return "POST".equals(r.method()) && allowedOrigin(r.url(), HttpUrl.parse(site()))
			&& "/api/runelite/v1/session/revoke".equals(r.url().encodedPath()) && r.url().query() == null;
	}

	final OkHttpClient readClient;

	@Inject
	public BingoApiClient(Gson gson, OkHttpClient client) {
		this.gson = gson;
		// Read timeout is generous because some server reads (board, evidence upload) can
		// take a while; tighter timeouts here will trip even on healthy servers.
		httpClient = client.newBuilder()
			.followRedirects(false)
			.followSslRedirects(false)
			.addInterceptor(pauseGate())
		// Network allow-list: only the selected Soulrend site and its enumerated
		// /api/runelite/v1 routes may be called; anything else is refused locally.
		.addInterceptor(chain -> {
			var url = chain.request().url();
			if (!allowedOrigin(url, HttpUrl.parse(site()))
				|| (knownSite() && !productionRequestAllowed(url, chain.request().method()))
				|| (isBingoIconPath(url.encodedPath()) && !"GET".equals(chain.request().method())))
				throw new IOException("Request blocked: not an allowed Soulrend API route.");
			return chain.proceed(chain.request());
		})
			.connectTimeout(10, TimeUnit.SECONDS)
			.readTimeout(90, TimeUnit.SECONDS)
			.writeTimeout(30, TimeUnit.SECONDS)
			.build();
		pushClient = httpClient.newBuilder().pingInterval(30, TimeUnit.SECONDS).build();
		// Reads the sidebar waits on (config, feed, board, cards) give up sooner: a panel stuck on
		// "Loading…" for a minute and a half is worse than one that says the site is slow and keeps
		// what it had. Uploads and submissions keep the long timeout above.
		readClient = httpClient.newBuilder()
			.readTimeout(20, TimeUnit.SECONDS)
			.build();
	}

	/** Prevent unsupported inherited endpoints from reaching the production Django site. */
	static boolean productionRouteAllowed(HttpUrl url) {
		return productionRequestAllowed(url, "GET") || productionRequestAllowed(url, "POST");
	}

	/** Default-deny every production route and verb that is not part of the reviewed API. */
	static boolean productionRequestAllowed(HttpUrl url, String method) {
		if (!allowedOrigin(url, HttpUrl.parse(site()))) return false;
		String path = url.encodedPath();
		boolean get = "GET".equals(method), post = "POST".equals(method);
		if (path.equals("/api/runelite/v1/hunts/current")) return get
			&& Set.of("character", "known", "here").containsAll(url.queryParameterNames());
		if (path.matches("/api/runelite/v1/hunts/rounds/[1-9][0-9]*/pictures/[1-9][0-9]*")) return get
			&& Set.of("character").equals(url.queryParameterNames());
		if (path.matches("/api/runelite/v1/(?:lower-the-better/(?:pilots/(?:discover|[1-9][0-9]*/capture)|attempts/[1-9][0-9]*/killcam)"
			+ "|hunts/rounds/[1-9][0-9]*/(?:find|state|guesses|ready|spot)"
			+ "|events/[1-9][0-9]*/captures/[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}/killcam)")) return post
			&& (url.query() == null || path.endsWith("/capture") && "filming=1".equals(url.query()));
		if (isBingoIconPath(path)) return get && url.query() == null;
		if (path.equals("/api/runelite/v1/device/start") || path.equals("/api/runelite/v1/device/poll")
			|| path.equals("/api/runelite/v1/session/revoke") || path.equals("/api/runelite/v1/character/verify")) return post;
		if (path.equals("/api/runelite/v1/live")) return get && url.query() == null;
		if (path.equals("/api/runelite/v1/me") || path.equals("/api/runelite/v1/events")) return get;
		if (path.equals("/api/runelite/v1/notifications")) return get || post;
		if (path.matches("/api/runelite/v1/events/[1-9][0-9]*/board")) return get;
        if (path.matches("/api/runelite/v1/events/[1-9][0-9]*/(?:plan|live-stats|inferred-evidence|cheer)")) return post
            && url.queryParameterNames().equals(Set.of("character"))
            && url.queryParameterValues("character").size() == 1
            && url.queryParameter("character") != null && !url.queryParameter("character").isBlank()
            && url.queryParameter("character").length() <= 12;
		return path.matches("/api/runelite/v1/events/[1-9][0-9]*/evidence") && (get || post);
	}

	static boolean productionMode() { return knownSite(); }

	/** True on a first-party Soulrend site (production or staging); false for an ad-hoc dev URL. */
	static boolean knownSite() { String s = site(); return CANONICAL_SITE.equals(s) || STAGING_SITE.equals(s); }

	static boolean allowedOrigin(HttpUrl url, HttpUrl expected) {
		return url != null && expected != null && url.scheme().equals(expected.scheme())
			&& url.host().equals(expected.host()) && url.port() == expected.port()
			&& url.username().isEmpty() && url.password().isEmpty();
	}

	/**
	 * Point the client at Soulrend with this Account Token.
	 *
	 * THE SITE IS FIXED ({@link #CANONICAL_SITE}); there is no Site URL to configure. What the client
	 * still holds back on is WHEN it uses it: the address is only live once there is a token, so an
	 * install nobody has signed into reaches nothing — every poll bails on an empty {@code apiUrl}.
	 * Sign-in itself goes to the constant directly ({@link #authUrl}), since it runs before any token.
	 */
	void configure(String playerToken) {
		this.playerToken = playerToken;
		apiUrl = playerToken == null || playerToken.trim().isEmpty() ? "" : site();
	}

	/** The site base URL in use, or "" while signed out (see {@link #configure}). */
	String getApiUrl() {
		return apiUrl == null ? "" : apiUrl;
	}

	/** A URL that must NOT carry a clan. */
	String rootUrl(String path) {
		return apiUrl + path;
	}

	/** The device sign-in pair — identity, not membership, and run BEFORE there is a token, so it
	 * cannot wait for {@code apiUrl}: always the fixed site. */
	static String authUrl(String path) {
		return site() + path;
	}

	/**
	 * Sets the in-game RSN of the locally logged-in account. The plugin should call this
	 * on every login (and clear it on logout). Null/empty values are tolerated — the
	 * server will fall back to "any active event" matching, but cross-account safety
	 * degrades.
	 */
	void setCurrentRsn(String rsn) {
		// Mid-login the client names the player "#Player2014" for a tick or two. No real name has a
		// '#', and stamping that one filed requests under a character that doesn't exist.
		currentRsn = rsn == null || rsn.isEmpty() || rsn.indexOf('#') >= 0 ? null : rsn;
	}

	/**
	 * Sets the stable Jagex account hash of the locally logged-in account. Call alongside
	 * {@link #setCurrentRsn} on login (and clear on logout). Pass the raw value from
	 * {@code client.getAccountHash()}; values that mean "not logged in" (null or -1) are
	 * treated as cleared.
	 */
	void setAccountHash(long hash) {
		accountHash = hash == -1L ? null : Long.toString(hash);
	}

	/**
	 * Soulrend — the only server this plugin talks to. There is no Site URL setting: one site serves every
	 * clan, and the clan is resolved from the Account Token.
	 *
	 * A fresh install contacts no server until someone starts sign-in. The sign-in UI names the
	 * destination before the click; after authentication, {@link #configure} enables requests with the
	 * resulting Account Token.
	 */
	public static final String CANONICAL_SITE = "https://soulrend.events";

	/** The staging site, for testing the plugin against unreleased website changes with test accounts. */
	public static final String STAGING_SITE = "https://staging.soulrend.events";

	/**
	 * The configured site in a release-compatible build; staging-only builds always resolve to
	 * {@link #STAGING_SITE} regardless of settings or development overrides.
	 */
	static volatile String site = SoulrendBuild.STAGING_ONLY ? STAGING_SITE : CANONICAL_SITE;

	static String site() {
		return SoulrendBuild.STAGING_ONLY ? STAGING_SITE : site;
	}

	static void useDevSite(String url) {
		if (SoulrendBuild.STAGING_ONLY && !STAGING_SITE.equals(url)) {
			throw new IllegalArgumentException("Staging development build requires the staging origin");
		}
		site = url;
	}

	/**
	 * True when there is no Account Token yet — the state the Sign-in button serves.
	 *
	 * The Sign-in button is the way in for a fresh install — it fills the token in itself
	 * (DeviceSignIn), so nobody has to copy anything out of the site.
	 */
	boolean needsSignIn() {
		return playerToken == null || playerToken.isEmpty();
	}

	// ---- Device-code sign-in (home-native RFC 8628; native v1) ----------

	/** POST /api/runelite/v1/device/start response. */
	public static class DeviceAuthStart {
		public String device_code, user_code, verification_url, verification_url_complete;
		public int interval, expires_in;
	}

	/** POST /api/runelite/v1/device/poll response — status: pending | slow_down | expired | denied | complete. */
	public static class DeviceAuthPoll {
		public String status, token;
		public int interval;
	}

	/** Installation metadata is a correlation hint, never a secret or authentication credential. */
	volatile InstallationIdentity installationIdentity;
	volatile SavedConnection savedConnection = new SavedConnection();

	void setInstallationIdentity(InstallationIdentity identity) {
		installationIdentity = identity;
	}

	/** Begin device sign-in with the installation's own local random identifier. */
	public DeviceAuthStart authStart() {
		var body = new HashMap<String, String>();
		var identity = installationIdentity;
		var id = identity == null ? null : identity.getOrCreate();
		if (id != null) body.put("installation_id", id);
		var platform = InstallationIdentity.platform();
		if (!platform.isEmpty()) body.put("platform", platform);
		body.put("device_name", InstallationIdentity.defaultName(platform));
		body.put("plugin_version", PLUGIN_VERSION);
		return getOrNull(plainRequest(authUrl("/api/runelite/v1/device/start"))
			.post(RequestBody.create(JSON, gson.toJson(body))), DeviceAuthStart.class);
	}

	/** GET /api/runelite/v1/me is deliberately separate from Anvil's profile/config wire. */
	static final class EventList {
        String username;
        List<EventSummary> events;
        /** Boards that ended in the last few minutes; absent on older servers. */
        List<EventSummary> recently_ended;
        /** Every event of this character, of any type, that just started or starts soon; null on older servers. */
        List<EventStart> starts;
        boolean rename_check_available;
    }
    static final class EventStart {
        String type, name;
        int id;
        long start_at_epoch;
        boolean started;
        boolean valid() {
            return type != null && type.matches("[a-z0-9_]{1,40}") && id > 0 && name != null && !name.isBlank();
        }
    }
    static final class EventSummary {
        int id;
        long start_at_epoch;
        Long board_release_at_epoch;
        Long prize_pool_gp;
        /** What the bingo plays for in words, sent when that is clan points instead of GP. */
        String prize;
        String name, status, team;
        List<String> characters;
        /** The bingo opened in the last few minutes; false on older servers. */
        boolean just_started;

        /** Empty when no prize is announced. */
        String prizeText() {
            if (prize != null && !prize.isBlank()) return prize;
            return prize_pool_gp == null ? ""
                : java.text.NumberFormat.getIntegerInstance().format(prize_pool_gp) + " GP";
        }
    }
    static final class CompletionFeed {
        long participation;
        Boolean team_finished;
        List<UnlockedTile> unlocked;
        List<ConfirmedTile> completed;
        List<ProgressTile> progress;
        /** What is drawn inside the game; absent on older servers. */
        Screen screen;
    }
    static final class Screen {
        ScreenBoard board;
        List<NeededItem> needed;
        boolean can_cheer;
        List<Cheer> cheers;
    }
    /** The main board; once that is finished the secret tiles, then the final tile. A place without a cell is a tile the team can't see yet. */
    static final class ScreenBoard {
        int rows, columns;
        /** 0 for the main board, else {@link UnlockedTile#SECRET} or {@link UnlockedTile#FINAL}. */
        int stage;
        List<ScreenCell> cells;
        /** Finished lines, each a list of places. */
        List<List<Integer>> lines;
    }
    static final class ScreenCell {
        int place, id, item_id;
        String name, icon_path, skill, unit;
        boolean done;
        Long value, target;
    }
    static final class NeededItem {
        int id;
        String tile;
    }
    static final class Cheer {
        String id, from;
    }
    static final class UnlockedTile {
        static final int SECRET = 1, FINAL = 2, MISSION = 3;
        int id, item_id;
        /** 0 is an ordinary tile. */
        int stage;
        String name, icon_path, skill;
        /** Missions only. */
        ObjectiveTiming timing;
    }
    static final class ProgressTile {
        int id;
        long revision, value, target, quantity;
        String name, contributor, unit, scope, icon_path;
        int item_id;
        /** Items found so far for a tile with a list of items; absent on older servers. */
        List<Integer> items;
        boolean self;
    }
    static final class ConfirmedTile {
        int id;
        String name, contributor, icon_path, skill, unit, scope;
        int item_id;
        /** Items that finished a tile with a list of items; absent on older servers. */
        List<Integer> items;
        Long value, target;
        boolean self;
    }
    static final class PrestartTile {
        int id, number;
        String name;
        public String toString() {
            return name == null || name.isBlank() ? "Board position #" + number : "#" + number + " · " + Ui.plainText(name);
        }
    }
    static final class TeamBoard {
        long start_at_epoch;
        List<PrestartTile> prestart_tiles;
        Long plan_revision;
        boolean plan_editable;
        String captain;
        List<BoardTile> tiles;
        List<ConfirmedTile> highlights;
        TeamProgress progress;
    }
    static final class TeamProgress {
        int visible, completed;
        Integer main_total, main_completed;
    }
    static final class CollaborationProgress {
        Integer minimum_players, qualifying_players;
        Long minimum_each, maximum_each;
        String mode, contribution_unit;

        String contributionUnit(String fallback) {
            if (!"independent_units".equals(mode)) return fallback;
            return unitSuffix(contribution_unit).isEmpty() ? null : contribution_unit;
        }

        String summary(String unit) {
            if (minimum_players == null || qualifying_players == null
                || minimum_players < 2 || minimum_players > 100 || qualifying_players < 0) return null;
            if ("useful_items".equals(mode)) {
                return String.format(java.util.Locale.ROOT, "%d / %d teammates · item each", qualifying_players, minimum_players);
            }
            if ("independent_units".equals(mode)) {
                return String.format(java.util.Locale.ROOT, "%d / %d teammates · useful unit each", qualifying_players, minimum_players);
            }
            if (minimum_each == null || minimum_each < 1) return null;
            return String.format(java.util.Locale.ROOT, "%d / %d teammates · %,d each",
                qualifying_players, minimum_players, minimum_each) + unitSuffix(unit);
        }
    }
    static final class ObjectiveStage {
        int number, needed;
        boolean locked;
        java.util.List<ObjectivePart> parts;
    }
    static final class ObjectivePart {
        int id;
        String label;
        long quantity, approved, projected;
    }
    static final class TeamAssignment {
        String name, intention;
        boolean mine;
    }
    static final class TeamNote {
        String author, body;
    }
    static final class TrackingExplanation {
        String method, summary, source, activity, difficulty;
        Integer quantity, item_id, max_duration_cs, min_raid_level;
        Boolean own_deathless;
    }
    static final class ObjectiveTiming {
        boolean mission, expired, exclusive, submission_closed;
        int points, first_bonus, point_delta;
        Integer step_minutes;
        String expires_at, release_at;
    }
    static final class NpcRequirement {
        String name;
        long value;
        Long target;
    }
    static final class TrackedRequirement {
        String name, unit;
        Long value, target, projected;
    }
    static final class BoardTile {
        ObjectiveTiming timing;
        TrackingExplanation tracking;
        List<TeamAssignment> assignments;
        List<TeamNote> team_notes;
        java.util.List<ObjectiveStage> composition;
        java.util.List<NpcRequirement> npc_requirements;
        String npc_strategy, wom_strategy, activity_strategy, combat_strategy, ca_strategy;
        java.util.List<TrackedRequirement> wom_targets, activity_targets, combat_targets, ca_targets;
        java.util.List<TrackedRequirement> trackedRequirements() {
            return wom_targets != null ? wom_targets : activity_targets != null ? activity_targets : combat_targets != null ? combat_targets : ca_targets;
        }
        String trackedStrategy() { return wom_targets != null ? wom_strategy : activity_targets != null ? activity_strategy : combat_targets != null ? combat_strategy : ca_strategy; }
        boolean composition_personal;
        int id;
        Long projected_amount, live_estimate;
        String name, status, value, target, scope, objective_type, metric, description, notes, icon_path, unit;
        int item_id;
        boolean allow_repeat;
        Long value_amount, target_amount, personal_amount, personal_useful_items, personal_useful_units;
        CollaborationProgress collaboration;
        boolean credited;
        String label() {
            if ("hidden".equals(status)) return "Hidden tile";
            if ("locked".equals(status)) return "Locked tile";
            return name + " · " + status + (target == null ? "" : " · " + value + "/" + target + unitSuffix(unit) + " " + scope);
        }
    }
    static String unitSuffix(String unit) {
        return unit != null && java.util.Set.of("sets", "unique items", "items", "GP", "kills", "XP", "KC", "clears", "completions", "requirements", "skills", "bosses", "tasks").contains(unit)
            ? " " + unit : "";
    }
    static boolean isBingoIconPath(String path) {
        return path != null && (path.matches("/static/(?:runelite-items|wom-metrics)/[a-z0-9_]+(?:\\.[0-9a-f]{12})?\\.png")
            || path.matches("/runescape-assets/(?:npc-icon|item-icon)/[1-9][0-9]{0,9}/")
            || path.matches("/runescape-assets/metric-icon/[a-z][a-z0-9_]{0,63}/")
            || path.matches("/runescape-assets/objective-icon/(?:loot|combat|activity|composite|skill|npc|achievement)/none/0/")
            || path.matches("/runescape-assets/objective-icon/(?:pool|all|distinct|any)/[1-9][0-9]{0,9}(?:-[1-9][0-9]{0,9}){0,3}/(?:[1-9]|[1-9][0-9]|1[01][0-9]|12[0-8])/"));
    }

    /** Most recent read-only bingo status. 401 means the saved device session is no longer valid. */
    volatile int lastBingoHttpStatus;

    <T> T bingoRead(String path, String token, String character, Class<T> type) {
        var url = HttpUrl.parse(authUrl("/api/runelite/v1/events" + path)).newBuilder();
        if (character != null) url.addQueryParameter("character", character);
        var request = plainRequest(url.build().toString())
            .header("Authorization", "Bearer " + token).get();
        try {
            return execute(readClient, request, (response, body) -> {
                lastBingoHttpStatus = response.code();
                return response.isSuccessful() ? gson.fromJson(body, type) : null;
            });
        } catch (IOException | JsonParseException e) {
            lastBingoHttpStatus = 0; // Offline/invalid response is not a revoked session.
            return null;
        }
    }

    /** Negotiated read; status belongs to this response, never the shared legacy status. */
    CompanionCatalogResponse companionCatalog(String token, String character) {
        if (!trackerIdentityMatches(token, character))
            return CompanionCatalogResponse.failure(CompanionCatalogResponse.State.PAUSED);
        var url = HttpUrl.parse(authUrl("/api/runelite/v1/events")).newBuilder()
            .addQueryParameter("view", "sidebar").addQueryParameter("companion_schema", "1")
            .addQueryParameter("character", character).build().toString();
        try {
            return execute(readClient, plainRequest(url).header("Authorization", "Bearer " + token).get(),
                (response, body) -> trackerIdentityMatches(token, character)
                    ? CompanionCatalogResponse.parse(response.code(), body)
                    : CompanionCatalogResponse.failure(CompanionCatalogResponse.State.PAUSED));
        } catch (IOException | RuntimeException e) {
            return CompanionCatalogResponse.failure(CompanionCatalogResponse.State.OFFLINE);
        }
    }

    int planningAction(int eventId, String token, String character, Map<String, Object> action) {
        if (token == null || !token.equals(playerToken) || isAccountPaused() || character == null
                || !Rsn.same(character, getCurrentRsn())) return 0;
        var url = HttpUrl.parse(authUrl("/api/runelite/v1/events/" + eventId + "/plan")).newBuilder()
            .addQueryParameter("character", character).build().toString();
        var request = plainRequest(url).header("Authorization", "Bearer " + token)
            .post(RequestBody.create(JSON, gson.toJson(action)));
        try {
            return execute(readClient, request, (response, body) -> response.code());
        } catch (IOException e) {
            return 0;
        }
    }

    /** "gz" for the teammate who finished this tile. Only ever sent by a click; the website picks the receiver. */
    boolean cheer(int eventId, int tileId, String token, String character) {
        var url = HttpUrl.parse(authUrl("/api/runelite/v1/events/" + eventId + "/cheer")).newBuilder()
            .addQueryParameter("character", character).build().toString();
        var request = plainRequest(url).header("Authorization", "Bearer " + token)
            .post(RequestBody.create(JSON, gson.toJson(java.util.Map.of("tile_id", tileId))));
        try {
            return execute(readClient, request, (response, body) -> response.isSuccessful());
        } catch (IOException e) {
            return false;
        }
    }

    // Both the sidebar and evidence polling use this gate. A failed lookup
    // must not turn each 15-second poll into an upstream WOM request.
    private long nextRenameCheckAt;

    private synchronized boolean reserveRenameCheck(String token, String character) {
        if (token == null || !token.equals(playerToken) || isAccountPaused()
            || character == null || character.isBlank() || !Rsn.same(character, getCurrentRsn())
            || System.currentTimeMillis() < nextRenameCheckAt) return false;
        nextRenameCheckAt = System.currentTimeMillis() + 3_600_000L;
        return true;
    }

    EventList bingoEvents(String token, String character) {
        return bingoEvents(token, character, false);
    }

    EventList bingoEvents(String token, String character, boolean sidebar) {
        EventList list = bingoRead(sidebar ? "?view=sidebar" : "", token, character, EventList.class);
        if (list == null || list.events == null || !list.events.isEmpty()
            || !list.rename_check_available || !reserveRenameCheck(token, character)) return list;
        // Only the actual observed RSN is submitted. The server independently
        // verifies already-owned WOM IDs; no aliases or linking on trust.
        var url = HttpUrl.parse(authUrl("/api/runelite/v1/character/verify")).newBuilder()
            .addQueryParameter("character", character).build().toString();
        var request = plainRequest(url).header("Authorization", "Bearer " + token)
            .post(RequestBody.create(JSON, "{}"));
        try {
            EventList verified = execute(readClient, request, (response, body) ->
                response.isSuccessful() ? gson.fromJson(body, EventList.class) : null);
            if (token.equals(playerToken) && Rsn.same(character, getCurrentRsn())
                && !isAccountPaused() && verified != null && verified.events != null) return verified;
        } catch (IOException | JsonParseException ignored) {
            // Existing read remains valid. Retry only after cooldown.
        }
        return list;
    }

    CompletionFeed bingoCompletions(int eventId, String token, String character) {
        var url = HttpUrl.parse(authUrl("/api/runelite/v1/events/" + eventId + "/board")).newBuilder()
            .addQueryParameter("view", "completions").addQueryParameter("screen", "1")
            .addQueryParameter("character", character).build().toString();
        try {
            return execute(readClient, plainRequest(url).header("Authorization", "Bearer " + token).get(),
                (response, body) -> {
                    // An explicit denial is not an outage: retire the cached
                    // participation and its queued popups immediately.
                    if (response.code() == 401 || response.code() == 403 || response.code() == 404) {
                        var denied = new CompletionFeed();
                        denied.completed = java.util.List.of();
                        return denied;
                    }
                    return response.isSuccessful() ? gson.fromJson(body, CompletionFeed.class) : null;
                });
        } catch (IOException | JsonParseException e) {
            return null;
        }
    }

    static final class EvidenceRules {
        List<AutomaticEvidence.Rule> rules;
        List<String> live_metrics;
    }

    EvidenceRules evidenceRules(int eventId, String token, String character) {
        return evidenceRules(eventId, token, character, false);
    }

    EvidenceRules evidenceRules(int eventId, String token, String character, boolean liveStats) {
        var url = evidenceUrl(eventId, character, true, ActivityEvidenceContract.uploadEnabled(), true);
        if (liveStats) url = HttpUrl.parse(url).newBuilder().addQueryParameter("live_stats", "1").build().toString();
        return getOrNull(plainRequest(url).header("Authorization", "Bearer " + token).get(), EvidenceRules.class);
    }

    int liveStatPreview(int eventId, String token, String character, Map<String, Map<String, Long>> samples) {
        if (!trackerIdentityMatches(token, character)) return 0;
        var url = HttpUrl.parse(authUrl("/api/runelite/v1/events/" + eventId + "/live-stats")).newBuilder()
            .addQueryParameter("character", character).build().toString();
        try {
            return execute(readClient, plainRequest(url).header("Authorization", "Bearer " + token)
                .post(RequestBody.create(JSON, gson.toJson(Map.of("samples", samples)))), (response, body) -> response.code());
        } catch (IOException e) {
            return 0;
        }
    }

    private String evidenceUrl(int eventId, String character, boolean batchCapable) {
        return evidenceUrl(eventId, character, batchCapable, false);
    }

    private String evidenceUrl(int eventId, String character, boolean batchCapable, boolean activityCapable) {
        return evidenceUrl(eventId, character, batchCapable, activityCapable, false);
    }

    private String evidenceUrl(int eventId, String character, boolean batchCapable, boolean activityCapable, boolean combatCapable) {
        var url = HttpUrl.parse(authUrl("/api/runelite/v1/events/" + eventId + "/evidence")).newBuilder()
            .addQueryParameter("character", character);
        if (batchCapable) url.addQueryParameter("item_batch", "2");
        if (activityCapable) url.addQueryParameter("activity", "1");
        if (combatCapable) url.addQueryParameter("combat_clear", "1");
        return url.build().toString();
    }

    static final class EvidenceUpload {
        final int httpStatus;
        final String proofStatus;
        final Long value, target;
        final ConfirmedTile completion;
        final ProgressTile progress;
        final long participation;
        boolean killcamWanted;

        EvidenceUpload(int httpStatus, String proofStatus, Number value, Number target, ConfirmedTile completion, ProgressTile progress, long participation) {
            this.httpStatus = httpStatus;
            this.proofStatus = proofStatus;
            this.value = value == null ? null : value.longValue();
            this.target = target == null ? null : target.longValue();
            this.completion = completion;
            this.progress = progress;
            this.participation = participation;
        }
    }

    private static final class EvidenceReceipt {
        String status;
        Long value, target;
        ConfirmedTile completion;
        ProgressTile progress;
        long participation;
        boolean killcam_wanted;
    }

    static MultipartBody evidenceBody(PendingSubmissionStore.PendingSubmission proof, byte[] image) {
        var body = new MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("tile", String.valueOf(proof.tileId))
            .addFormDataPart("capture_id", proof.runeliteCaptureId)
            .addFormDataPart("captured_at", java.time.Instant.ofEpochMilli(proof.timestamp).toString());
        if (proof.combatFact != null) {
            if (!CombatEvidenceContract.validPending(proof))
                throw new IllegalArgumentException("Invalid combat evidence");
            body.addFormDataPart("combat_fact", proof.combatFact);
        } else if (proof.activityEvidence != null) {
            if (!ActivityEvidenceContract.validPending(proof))
                throw new IllegalArgumentException("Invalid activity evidence");
            body.addFormDataPart("activity_evidence", proof.activityEvidence.toString())
                .addFormDataPart("activity_epoch", proof.activityEpoch);
        } else if (proof.itemBatch != null) {
            body.addFormDataPart("source", proof.evidenceSource)
                .addFormDataPart("item_batch", proof.itemBatch.toString());
        } else {
            body.addFormDataPart("kind", proof.evidenceKind)
                .addFormDataPart("objective_id", String.valueOf(proof.evidenceId));
            if ("ca".equals(proof.evidenceKind)) {
                body.addFormDataPart("repeat", proof.evidenceRepeat ? "1" : "0");
            } else {
                body.addFormDataPart("source", proof.evidenceSource)
                    .addFormDataPart("quantity", String.valueOf(proof.amount));
            }
        }
        body.addFormDataPart("image", "evidence.jpg", RequestBody.create(MediaType.parse("image/jpeg"), image));
        return body.build();
    }

    /** @param filmed whether a film of the fight is ready or on its way, so the website can say that it follows */
    EvidenceUpload uploadEvidence(PendingSubmissionStore.PendingSubmission proof, String token, byte[] image, boolean filmed) throws IOException {
        if (proof.manualOnly || proof.tileId <= 0) return new EvidenceUpload(400, null, null, null, null, null, 0);
        boolean batch = "item_pool".equals(proof.evidenceKind) || "loot_value".equals(proof.evidenceKind);
        boolean activity = "activity".equals(proof.evidenceKind);
        boolean combat = "combat_clear".equals(proof.evidenceKind);
        if (batch != (proof.itemBatch != null) || activity != (proof.activityEvidence != null)
            || combat != (proof.combatFact != null) || combat && !CombatEvidenceContract.validPending(proof)
            || (activity && (!ActivityEvidenceContract.uploadEnabled() || !ActivityEvidenceContract.validPending(proof))))
            return new EvidenceUpload(400, null, null, null, null, null, 0);
        if (proof.inferredDuplicate && (batch || activity || combat || proof.amount != 1
                || !("drop".equals(proof.evidenceKind) || "gain".equals(proof.evidenceKind))))
            return new EvidenceUpload(400, null, null, null, null, null, 0);
        String url = proof.inferredDuplicate
            ? HttpUrl.parse(authUrl("/api/runelite/v1/events/" + proof.eventId + "/inferred-evidence")).newBuilder()
                .addQueryParameter("character", proof.capturedRsn).build().toString()
            // The receipt then says whether a film of the fight may follow.
            : evidenceUrl(proof.eventId, proof.capturedRsn, batch, activity, combat) + "&killcam=1" + (filmed ? "&filming=1" : "");
        return execute(httpClient, plainRequest(url)
            .header("Authorization", "Bearer " + token).post(evidenceBody(proof, image)),
            (reply, data) -> {
                String proofStatus = null;
                Long value = null, target = null;
                ConfirmedTile completion = null;
                ProgressTile progress = null;
                long participation = 0;
                boolean killcamWanted = false;
                if (reply.isSuccessful()) {
                    try {
                        var receipt = gson.fromJson(data, EvidenceReceipt.class);
                        if (receipt != null) {
                            proofStatus = receipt.status;
                            value = receipt.value;
                            target = receipt.target;
                            completion = receipt.completion;
                            progress = receipt.progress;
                            participation = receipt.participation;
                            killcamWanted = receipt.killcam_wanted;
                        }
                    } catch (JsonParseException ignored) {
                        // The HTTP receipt still acknowledges the upload.
                    }
                }
                var upload = new EvidenceUpload(reply.code(), proofStatus, value, target, completion, progress, participation);
                upload.killcamWanted = killcamWanted;
                return upload;
            });
    }

    /** Off the game thread: packs a filmed fight and sends it, once more if no answer came. */
    void sendKillcam(String path, String token, java.util.function.BooleanSupplier allowed, KillcamClip clip) throws IOException {
        byte[] film = clip.fitting(gson, true);
        boolean extras = film.length <= KillcamClip.MAX_BYTES;
        if (!extras) film = clip.fitting(gson, false);
        if (film.length > KillcamClip.MAX_BYTES) throw new IOException("Killcam too large");
        for (int left = 1; ; left--) {
            if (!allowed.getAsBoolean()) throw new IOException("Signed-in identity changed");
            var request = plainRequest(site() + path).header("Authorization", "Bearer " + token)
                .post(RequestBody.create(MediaType.parse("application/octet-stream"), film));
            int code;
            try { code = execute(readClient, request, (response, body) -> response.code()); }
            catch (IOException lost) {
                if (left > 0) continue;
                throw lost;
            }
            if (code == 400 && extras) { // An older website does not know the extras.
                extras = false;
                film = clip.fitting(gson, false);
                left++;
                continue;
            }
            if (code != 201 && code != 200) throw new IOException("Killcam refused (HTTP " + code + ")");
            return;
        }
    }

    /** One account inbox across the website and RuneLite; no clan routes or gameplay actions. */
    static final class NotificationInbox {
        List<NotificationItem> items;
        int unread_count;
        String next_cursor;
    }
    static final class NotificationItem {
        long id;
        String category, kind, title, description, created_at, read_at, url;
        boolean mention, critical;
    }

    NotificationInbox readNotifications(String tab, String cursor) {
        var token = playerToken;
        if (token == null || token.trim().isEmpty() || accountPaused) return null;
        var url = HttpUrl.parse(authUrl("/api/runelite/v1/notifications")).newBuilder();
        url.addQueryParameter("tab", tab == null ? "all" : tab);
        if (cursor != null && !cursor.isEmpty()) url.addQueryParameter("cursor", cursor);
        return getOrNull(plainRequest(url.build().toString())
            .header("Authorization", "Bearer " + token.trim()).get(), NotificationInbox.class);
    }

    NotificationInbox notificationCount() {
        var token = playerToken;
        if (token == null || token.trim().isEmpty() || accountPaused) return null;
        return getOrNull(plainRequest(authUrl("/api/runelite/v1/notifications?count=1"))
            .header("Authorization", "Bearer " + token.trim()).get(), NotificationInbox.class);
    }

    NotificationInbox markNotificationRead(Long id) {
        var token = playerToken;
        if (token == null || token.trim().isEmpty() || accountPaused) return null;
        var data = new HashMap<String, Object>();
        data.put("action", id == null ? "read_all" : "read");
        if (id != null) data.put("id", id);
        return getOrNull(plainRequest(authUrl("/api/runelite/v1/notifications"))
            .header("Authorization", "Bearer " + token.trim())
            .post(RequestBody.create(JSON, gson.toJson(data))), NotificationInbox.class);
    }

    static final class RuneLiteIdentity {
		String username;
		DeviceInfo device;
	}

	static final class DeviceInfo {
		String name, expires_at;
		int session_id;
		boolean activated;
	}

	RuneLiteIdentity identityForToken(String token) {
		if (token == null || token.isEmpty()) return null;
		return getOrNull(plainRequest(authUrl("/api/runelite/v1/me"))
			.header("Authorization", "Bearer " + token).get(), RuneLiteIdentity.class);
	}

	/** Probe both authorization state and current device label in one GET.
	 * A network/server failure is unknown, not an explicit revocation. */
	static final class SessionProbe {
		final boolean authorized;
		final RuneLiteIdentity identity;

		SessionProbe(boolean authorized, RuneLiteIdentity identity) {
			this.authorized = authorized;
			this.identity = identity;
		}
	}

	SessionProbe probeSession(String token) {
		if (token == null || token.isBlank() || accountPaused) return null;
		try {
			return execute(readClient, plainRequest(authUrl("/api/runelite/v1/me"))
				.header("Authorization", "Bearer " + token).get(), (response, body) -> {
					if (response.code() == 401) return new SessionProbe(false, null);
					if (!response.isSuccessful()) return null;
					return new SessionProbe(true, gson.fromJson(body, RuneLiteIdentity.class));
				});
		} catch (IOException | JsonParseException e) {
			return null;
		}
	}

	Boolean tokenStillValid(String token) {
		SessionProbe probe = probeSession(token);
		return probe == null ? null : probe.authorized;
	}


	/**
	 * Pings keep the push socket honest: without them a connection that died quietly (sleep, a Wi-Fi
	 * change, an expired NAT entry) sends no close and no failure, and the plugin would believe it's
	 * live — polling slowly — forever. Derived from the injected client, so it shares its pool.
	 */
	final OkHttpClient pushClient;

    // Fixed first-party endpoint: no ticket-supplied URL or legacy API.
    static Request soulrendLiveRequest(String token, String character) {
        if (token == null || !token.matches("srp_[A-Za-z0-9_-]{43}")
            || character == null || !character.matches("[A-Za-z0-9 _-]{1,12}")) return null;
        return plainRequest(site() + "/api/runelite/v1/live")
            .header("Origin", site())
            .header("Authorization", "Bearer " + token)
            .header("X-Soulrend-Character", character).build();
    }

    WebSocket openSoulrendPush(String scope, WebSocketListener listener) {
        String token = playerToken, character = getCurrentRsn();
        if (!productionMode() || isAccountPaused() || token == null || character == null
            || !scope.equals(PushSocket.soulrendScope(token, character))) return null;
        var request = soulrendLiveRequest(token, character);
        return request == null ? null : pushClient.newWebSocket(request, listener);
    }

	/** Poll the device sign-in. Null on transport failure (caller treats as a pending tick). */
	public DeviceAuthPoll authPoll(String deviceCode) {
		if (deviceCode == null || deviceCode.isEmpty()) return null;
		return getOrNull(plainRequest(authUrl("/api/runelite/v1/device/poll")).post(RequestBody.create(MediaType.parse("application/json"),
			gson.toJson(singletonMap("device_code", deviceCode)))), DeviceAuthPoll.class);
	}

	/**
	 * POST /api/runelite/v1/session/revoke: revoke this token on the site, so Sign out ends it everywhere.
	 * Call BEFORE the token is cleared. Best effort on the HTTP pool: a failure, or an older site's
	 * 404, is ignored and never holds up the sign-out.
	 */
	void revokeToken() {
		if (needsSignIn()) return;
		var req = publicRequest(authUrl("/api/runelite/v1/session/revoke")).post(RequestBody.create(null, new byte[0]));
		interactiveExecutor().execute(() -> getOrNull(req, Object.class));
	}

	/** An unauthenticated request carrying only the plugin version. */
	static Request.Builder plainRequest(String url) {
		return new Request.Builder().url(url).header("X-Soulrend-Plugin-Version", PLUGIN_VERSION);
	}

	/**
	 * A GET that sends the Account Token when there is one — never X-RSN or the account hash: a lookup
	 * is usually about somebody else, so the identity headers that drive claims have no business here.
	 *
	 * Also the token-optional calls (weekly leaderboard, hello). Those were written against a site that
	 * WAS a clan; on the canonical address, which names none, the token is the only thing that can say
	 * which clan the caller means. A caller without a token gets exactly what it got before.
	 */
	Request.Builder publicRequest(String url) {
		var rb = plainRequest(url).get();
		var token = playerToken;
		if (token != null && !token.trim().isEmpty()) rb.header("Authorization", "Bearer " + token.trim());
		return rb;
	}

	/** Reads one response: status and headers on {@code r}, its body already read as text ("" when none). */
	interface Reply<T> {
		T read(Response r, String body) throws IOException;
	}

	/**
	 * Every blocking call goes through here, so each one trips {@link OffThread} if it lands on a thread
	 * that must not wait. {@code client} is deliberate: {@link #readClient} for reads the sidebar waits on,
	 * {@link #httpClient} for writes and uploads. {@code reply} sees every status; one it refuses is thrown
	 * as an {@link HttpStatusException} (or a subclass), so a caller can tell a refusal by its code.
	 */
	static final long MAX_JSON_RESPONSE_BYTES = 16L * 1024 * 1024;

	/** Bound decompressed JSON bytes before parsing, including chunked responses. */
	static String boundedResponse(ResponseBody body) throws IOException {
		if (body == null) return "";
		if (body.contentLength() > MAX_JSON_RESPONSE_BYTES || body.source().request(MAX_JSON_RESPONSE_BYTES + 1))
			throw new IOException("Soulrend response exceeds size limit");
		return body.source().readUtf8();
	}

	<T> T execute(OkHttpClient client, Request.Builder request, Reply<T> reply) throws IOException {
		var req = request.build();
		OffThread.check("HTTP " + req.method() + " " + req.url().encodedPath());
		try (var r = client.newCall(req).execute()) {
			return reply.read(r, boundedResponse(r.body()));
		}
	}

	/** Parse a 2xx body as {@code type}; null on any other status or a transport/parse failure. */
	<T> T getOrNull(Request.Builder request, Class<T> type) {
		try {
			return execute(readClient, request, (r, body) -> {
				if (!r.isSuccessful()) throw new HttpStatusException("HTTP " + r.code(), r.code());
				return gson.fromJson(body, type);
			});
		} catch (IOException | JsonParseException e) {
			return null;
		}
	}

	/**
	 * Plugin semver, read from the same resource build.gradle uses as its version source
	 * (src/main/resources/com/soulrend/version.txt). Sent on every site call as
	 * X-Soulrend-Plugin-Version so sites can see which plugin versions their members run.
	 */
	static final String PLUGIN_VERSION = loadPluginVersion();

	static String loadPluginVersion() {
		try (var in = BingoApiClient.class.getResourceAsStream("version.txt")) {
			return in == null ? "unknown" : new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
		} catch (IOException e) {
			return "unknown";
		}
	}

	boolean isConfigured() {
		return isSignedIn() && !accountPaused;
	}

	/** Signed in at all, whether or not the logged-in character is paused. For the panel's account row. */
	boolean isSignedIn() {
		return !getApiUrl().isEmpty() && !needsSignIn();
	}




	/** The bytes as a JPEG or PNG part, by their first bytes. */
	static RequestBody image(byte[] b) {
		return RequestBody.create(isJpeg(b) ? JPEG : PNG, b);
	}


	/** A non-2xx answer, from any call: every refusal this client throws is one, so callers can go by {@link #code}. */
	static class HttpStatusException extends IOException {
		final int code;
		/**
		 * What a player reads in chat. {@link #getMessage()} keeps the diagnostic "context: HTTP n —
		 * body" for the log and the retry loop; this is the site's own sentence (or a plain one).
		 */
		String playerMessage;

		HttpStatusException(String message, int code) {
			super(message);
			this.code = code;
		}

		HttpStatusException withPlayerMessage(String m) {
			playerMessage = m;
			return this;
		}
	}

	/**
	 * The words for a chat line about a failed request. Never the raw response: a JSON blob in chat
	 * reads as a bug report, not an explanation.
	 */
	static String forPlayer(IOException e) {
		if (e instanceof HttpStatusException) {
			var h = (HttpStatusException) e;
			return h.playerMessage != null ? h.playerMessage : friendlyError(h.code, null);
		}
		return "couldn't reach the site";
	}


	/** A map that drops its eldest entry (least recently used with {@code lru}, else first put) past {@code max}. */
	static <K, V> Map<K, V> capped(int max, boolean lru) {
		return new LinkedHashMap<K, V>(16, 0.75f, lru) {
			protected boolean removeEldestEntry(Map.Entry<K, V> e) {
				return size() > max;
			}
		};
	}



	/** A page on the site this plugin talks to: a view's link names a path, never a host. */
	String siteLink(String path) {
		var base = HttpUrl.parse(getApiUrl().isEmpty() ? site() : getApiUrl());
		var url = base == null ? null : base.resolve(path);
		return url == null || (SoulrendBuild.STAGING_ONLY && !allowedOrigin(url, HttpUrl.parse(STAGING_SITE))) ? site() : url.toString();
	}

	static final int THUMB_MAX_BYTES = 2 * 1024 * 1024;
	/** Public, same-origin native objective artwork, cached at the native tile size. */
	final Map<String, Icon> thumbs = new LinkedHashMap<String, Icon>(16, 0.75f, true) {
		protected boolean removeEldestEntry(Map.Entry<String, Icon> e) {
			return size() > 50;
		}
	};

	Icon cachedObjectiveIcon(String path) {
		if (!isBingoIconPath(path)) return null;
		synchronized (thumbs) {
			return thumbs.get(path);
		}
	}

	/** A picture the site doesn't have yet is asked again after a minute, not with every change of the board. */
	static final long ICON_RETRY_MS = 60_000;
	private final Map<String, Long> missingIcons = new ConcurrentHashMap<>();

	void objectiveIcon(String path, Consumer<Icon> done) {
		if (!isBingoIconPath(path)) {
			done.accept(null);
			return;
		}
		Icon hit = cachedObjectiveIcon(path);
		if (hit != null) {
			done.accept(hit);
			return;
		}
		if (System.currentTimeMillis() < missingIcons.getOrDefault(path, 0L)) {
			done.accept(null);
			return;
		}
		var url = HttpUrl.parse(siteLink(path));
		var base = HttpUrl.parse(siteLink("/"));
		if (url == null || base == null || !url.host().equals(base.host())
			|| !url.scheme().equals(base.scheme()) || url.port() != base.port()) {
			done.accept(null);
			return;
		}
		readClient.newCall(plainRequest(url.toString()).get().build()).enqueue(new Callback() {
			public void onFailure(Call call, IOException e) {
				done.accept(null);
			}
			public void onResponse(Call call, Response r) {
				Icon img = null;
				try (var res = r) {
					var body = res.body();
					if (res.isSuccessful() && body != null && body.contentLength() <= THUMB_MAX_BYTES
						&& !body.source().request(THUMB_MAX_BYTES + 1L)) {
						var still = fit(decodeSmall(body.source().buffer().readByteArray(), 32, 32), 32, 32);
						img = still == null ? null : new ImageIcon(still);
					}
				} catch (IOException | RuntimeException ignored) {
				}
				if (img != null) {
					synchronized (thumbs) { thumbs.put(path, img); }
				} else missingIcons.put(path, System.currentTimeMillis() + ICON_RETRY_MS);
				done.accept(img);
			}
		});
	}


	/** {@code src} scaled to fit inside w x h (never up). */
	/** Larger than this many pixels is refused unread: a few compressed KB can claim gigabytes decoded. */
	static final long THUMB_MAX_PIXELS = 4096L * 4096L;

	/**
	 * Decode an image no bigger than it needs to be: its size is read from the header first (refused
	 * past {@link #THUMB_MAX_PIXELS}), and a large one is decoded subsampled to about {@code w}×{@code h},
	 * so neither a decompression bomb nor an honest full-screen shot costs more than a thumbnail's
	 * memory. Null when unreadable or refused.
	 */
	static BufferedImage decodeSmall(byte[] bytes, int w, int h) {
		try (var in = javax.imageio.ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
			var readers = in == null ? null : javax.imageio.ImageIO.getImageReaders(in);
			if (readers == null || !readers.hasNext()) return null;
			var reader = readers.next();
			try {
				reader.setInput(in, true, true);
				int sw = reader.getWidth(0);
				int sh = reader.getHeight(0);
				if (sw <= 0 || sh <= 0 || (long) sw * sh > THUMB_MAX_PIXELS) return null;
				var param = reader.getDefaultReadParam();
				int step = Math.max(1, Math.min(sw / Math.max(1, w), sh / Math.max(1, h)));
				param.setSourceSubsampling(step, step, 0, 0);
				return reader.read(0, param);
			} finally {
				reader.dispose();
			}
		} catch (IOException | RuntimeException | OutOfMemoryError e) {
			return null;
		}
	}

	static BufferedImage fit(BufferedImage src, int w, int h) {
		if (src == null) return null;
		var k = Math.min(1, Math.min(w / (double) src.getWidth(), h / (double) src.getHeight()));
		int tw = Math.max(1, (int) Math.round(src.getWidth() * k));
		int th = Math.max(1, (int) Math.round(src.getHeight() * k));
		var out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
		var g = out.createGraphics();
		g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(src, 0, 0, tw, th, null);
		g.dispose();
		return out;
	}


	/**
	 * Where to run a fetch a person is waiting on (a lookup, a compare, a log page).
	 *
	 * NOT RuneLite's injected ScheduledExecutorService: that is ONE thread shared by every plugin, so
	 * a blocking call queued there waits behind every other plugin's work and our own polls and
	 * uploads — a right-click lookup could sit for seconds behind a screenshot upload. OkHttp's
	 * dispatcher pool belongs to the client's own HTTP stack (the pool its async calls run on), so
	 * this adds no thread of ours and the shared thread stays free.
	 */
	ExecutorService interactiveExecutor() {
		return httpClient.dispatcher().executorService();
	}

	/** {@code body} as a JSON object, or null when it isn't one. */
	static JsonObject jsonObject(String body) {
		try {
			var json = new JsonParser().parse(body);
			return json.isJsonObject() ? json.getAsJsonObject() : null;
		} catch (RuntimeException e) {
			return null;
		}
	}

	/** A primitive member as a string, or null when {@code json} is null or the member isn't a primitive. */
	static String jsonString(JsonObject json, String key) {
		var e = json == null ? null : json.get(key);
		return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
	}


	/** {key, value, ...} as a JSON object, values as addProperty/add would store them. */
	static JsonObject obj(Object... kv) {
		var o = new JsonObject();
		for (int i = 0; i < kv.length; i += 2) {
			var v = kv[i + 1];
			o.add((String) kv[i], v == null ? JsonNull.INSTANCE : v instanceof JsonElement ? (JsonElement) v
				: v instanceof Number ? new JsonPrimitive((Number) v) : v instanceof Boolean ? new JsonPrimitive((Boolean) v) : new JsonPrimitive(v.toString()));
		}
		return o;
	}

	static RequestBody json(JsonObject payload) {
		return RequestBody.create(JSON, payload.toString());
	}

    /** Read pinned progress exclusively through the authenticated native board. */
    TileTracker.Progress fetchTileProgress(int eventId, int tileId) {
        return fetchTileProgresses(eventId, java.util.List.of(tileId)).get(tileId);
    }

    /** One fresh authorized board read per event in a poll; no cross-poll cache. */
    java.util.Map<Integer, TileTracker.Progress> fetchTileProgresses(int eventId, java.util.Collection<Integer> tileIds) {
        String token = playerToken, character = getCurrentRsn();
        var ids = new java.util.LinkedHashSet<Integer>();
        for (Integer id : tileIds) if (id != null && id > 0) ids.add(id);
        if (!isConfigured() || character == null || character.isBlank() || eventId <= 0 || ids.isEmpty())
            return java.util.Collections.emptyMap();
        var url = HttpUrl.parse(authUrl("/api/runelite/v1/events/" + eventId + "/board")).newBuilder()
            .addQueryParameter("character", character).addQueryParameter("view", "tracker").build().toString();
        try {
            return execute(readClient, plainRequest(url).header("Authorization", "Bearer " + token).get(), (response, body) -> {
                var result = new java.util.HashMap<Integer, TileTracker.Progress>();
                if (!trackerIdentityMatches(token, character)) return result;
                if (response.code() == 401 || response.code() == 403 || response.code() == 404) {
                    for (int id : ids) result.put(id, TileTracker.Progress.GONE);
                    return result;
                }
                if (!response.isSuccessful()) return result;
                var board = gson.fromJson(body, TeamBoard.class);
                for (int id : ids) {
                    var progress = trackerProjection(board, id);
                    if (progress != null && progress != TileTracker.Progress.GONE) {
                        progress.token = token;
                        progress.character = character;
                    }
                    result.put(id, progress);
                }
                return result;
            });
        } catch (IOException | JsonParseException e) {
            return java.util.Collections.emptyMap();
        }
    }

    boolean trackerIdentityMatches(String token, String character) {
        return token != null && character != null && isConfigured() && !isAccountPaused()
            && java.util.Objects.equals(token, playerToken) && Rsn.same(character, getCurrentRsn());
    }

    static TileTracker.Progress trackerProjection(TeamBoard board, int tileId) {
        if (board == null || board.tiles == null) return null;
        if (board.prestart_tiles != null && board.start_at_epoch > 0) {
            for (var tile : board.prestart_tiles) {
                if (tile == null || tile.id != tileId || tile.number <= 0) continue;
                var p = new TileTracker.Progress();
                p.canonical = true;
                p.phase = "upcoming";
                p.tileId = tile.id;
                p.label = tile.toString();
                p.planningReleased = tile.name != null && !tile.name.isBlank();
                p.startsAt = java.time.Instant.ofEpochSecond(board.start_at_epoch).toString();
                return p;
            }
        }
        for (var tile : board.tiles) {
            if (tile == null || tile.id != tileId || tile.name == null
                || "hidden".equals(tile.status) || "locked".equals(tile.status)) continue;
            var p = new TileTracker.Progress();
            p.canonical = true;
            p.phase = "active";
            p.tileId = tileId;
            p.label = Ui.plainText(tile.name);
            p.goal = tile.target_amount == null ? 1 : Math.max(1, tile.target_amount);
            p.status = tile.status;
            p.scope = tile.scope;
            p.unit = tile.unit;
            p.projected = tile.projected_amount;
            p.numeric = tile.target_amount != null && tile.value_amount != null;
            p.maximumEach = tile.collaboration == null ? null : tile.collaboration.maximum_each;
            p.collaboration = tile.collaboration;
            p.npcStrategy = tile.npc_strategy;
            p.note = tile.notes;
            p.composition = tile.composition;
            p.npcRequirements = tile.npc_requirements;
            p.trackedRequirements = tile.trackedRequirements();
            p.compositionPersonal = tile.composition_personal;
            var own = new TileTracker.Team();
            own.mine = true;
            own.complete = tile.credited;
            own.current = tile.value_amount == null ? (tile.credited ? 1 : 0) : Math.max(0, tile.value_amount);
            if (tile.personal_amount != null && tile.personal_amount >= 0) {
                var member = new TileTracker.Member();
                member.mine = true;
                member.amount = tile.personal_amount;
                own.members = java.util.List.of(member);
            }
            p.teams = java.util.List.of(own);
            return p;
        }
        return TileTracker.Progress.GONE;
    }




	/**
	 * A submission the server rejected for good — the tile's already complete, the event ended, the
	 * data's invalid — so retrying it will never succeed. The retry loop drops these instead of
	 * looping forever (the "Get 5M in PvP Loot already complete, keeps retrying" bug).
	 */
	static class PermanentSubmissionException extends HttpStatusException {
		PermanentSubmissionException(String message, int code) {
			super(message, code);
		}
	}


	/**
	 * A server that told us to wait, and for how long.
	 *
	 * The site limits a whole-log push to one a minute per member; a client that keeps firing into
	 * that learns nothing and costs the clan's server a request every time. Carrying the wait means
	 * the plugin can hold off instead of guessing, and tell the player a number.
	 */
	static class RateLimitedException extends HttpStatusException {
		final long retryAfterMs;

		RateLimitedException(String message, long retryAfterMs) {
			super(message, 429);
			this.retryAfterMs = retryAfterMs;
		}
	}

	/**
	 * The server's own words, or a plain sentence when it didn't offer any.
	 *
	 * Responses are JSON; players are not. "HTTP 429 — {"error":"...","retryAfterMs":49445}" in a
	 * chat box is the shape of a bug report, not an explanation, so the message field is unwrapped
	 * and everything else gets a sentence written for a person.
	 */
	static String friendlyError(int code, String body) {
		// Not JSON, or not the shape we expect — fall through to the generic wording.
		var serverSaid = jsonString(jsonObject(body), "error");
		if (serverSaid != null && !serverSaid.isEmpty()) return serverSaid;
		return code == 401 || code == 403 ? "your account token isn't valid for this clan's site"
			: code == 404 ? "this clan's site doesn't have that endpoint yet"
			: code == 413 ? "that was too large for the site to accept"
			: code == 429 ? "the site is asking us to slow down"
			: code >= 500 ? "the clan's site is having trouble" : "the site refused it (HTTP " + code + ")";
	}

	/** Classify an HTTP submission failure for the retry loop. */
	static HttpStatusException submissionError(String context, int code, String responseBody) {
		return classified(context + ": HTTP " + code + " — " + responseBody, code, responseBody);
	}

	/** Permanent (a 4xx other than 401/408/429 — RetryPolicy). */
	static HttpStatusException classified(String message, int code, String body) {
		return (RetryPolicy.isPermanent(code)
			? new PermanentSubmissionException(message, code)
			: new HttpStatusException(message, code)).withPlayerMessage(friendlyError(code, body));
	}


	/** A one-element array. */
	static JsonArray one(JsonElement e) {
		var a = new JsonArray();
		a.add(e);
		return a;
	}

}
