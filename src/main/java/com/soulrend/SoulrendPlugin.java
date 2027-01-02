package com.soulrend;

import static java.util.Locale.ROOT;
import static com.soulrend.ChatPatterns.find;
import static com.soulrend.BingoApiClient.capped;
import static net.runelite.api.ChatMessageType.*;
import static java.util.Collections.*;
import static javax.swing.SwingUtilities.invokeLater;
import com.soulrend.ChatPalette.Tone;
import lombok.*;
import com.soulrend.BingoApiClient.*;
import com.soulrend.SoulrendSidebarDataSource.AccountRow;
import com.google.gson.*;
import com.google.inject.Provides;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.*;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.callback.Hooks;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.*;
import net.runelite.client.game.*;
import net.runelite.client.plugins.*;
import net.runelite.client.plugins.loottracker.LootReceived;
import net.runelite.client.plugins.playerindicators.*;
import net.runelite.http.api.loottracker.LootRecordType;
import net.runelite.client.ui.*;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;
import net.runelite.client.util.*;

import javax.imageio.ImageIO;
import javax.inject.*;
import javax.swing.SwingUtilities;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.time.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.*;
import java.util.regex.*;
import java.util.stream.Stream;

@Slf4j
@PluginDescriptor(
		name = "Soulrend",
		description = "Soulrend event companion. Connects to " + SoulrendBuild.SITE_HOST + " and shares linked character data, activity and enabled screenshot uploads.",
		tags = {"soulrend", "bingo", "overlay", "drops", "loot", "clan", "event"},
		// Required by getPluginDirectory(), which throws without it — the directory is named after it.
		internalName = SoulrendBuild.INTERNAL_NAME
)

public class SoulrendPlugin extends Plugin {
	@Inject
	Client client;

	@Inject
	ClientThread clientThread;

	@Inject
	SoulrendConfig config;

	@Inject
	OverlayManager overlayManager;

	// Always-on progress sidebar — a toolbar PluginPanel showing per-clan tile progress. Reads
	// through SoulrendSidebarDataSource (see provideSidebarDataSource).
	@Inject
	ClientToolbar clientToolbar;

	@Inject
	SoulrendSidebarPanel sidebarPanel;

	NavigationButton sidebarNavButton;
	volatile BudgetPilotController budgetPilot;
    private BudgetValueOverlay budgetValueOverlay;
	/** Round-based events such as Hide & Seek. */
	volatile HuntClient hunts;
	private volatile HuntSpotCamera huntCamera;
	private HuntOverlay huntOverlay;
	private HuntMomentOverlay huntMoments;
	private List<HuntAreaOverlay> huntAreas = List.of();
	/** The team boards as drawn inside the game. */
	final TeamScreen teamScreen = new TeamScreen();
	private final FightQuiet fight = new FightQuiet();
	private NeededItems neededItems;
	private BoardOverlay boardOverlay;
	CelebrationOverlay celebration;

	@Inject
	TooltipManager tooltipManager;

	@Inject
	TileIcons tileIcons;

	private final Hooks.RenderableDrawListener huntDraw = (renderable, ui) -> {
		var current = hunts;
		var camera = huntCamera;
		return (camera == null || camera.draw(renderable)) && (current == null || current.draw(renderable, ui));
	};

	@Inject
	Hooks hooks;

	@Inject
	BingoClogBannerOverlay clogBanner;
	@Inject
	TileTracker tileTracker;
	/** Authenticated native WebSocket invalidations. */
	PushSocket pushSocket;

	@Inject
	BannerSoundService bannerSound;

	// One-shot guard so the "no banner clips yet" nudge prints at most once per session.

	@Inject
	DrawManager drawManager;

	@Inject
	ConfigManager configManager;

	@Inject
	PluginManager pluginManager;

	@Inject
	BingoApiClient apiClient;

	@Inject
	ItemManager itemManager;

	@Inject
	NPCManager npcManager;

	@Inject
	PendingSubmissionStore pendingSubmissionStore;
	final BingoCompletionMonitor bingoCompletions = new BingoCompletionMonitor(this);
	final BingoStartReminder bingoStartReminder = new BingoStartReminder();
	final EventStartAnnouncer eventStarts = new EventStartAnnouncer(this);
	final AutomaticEvidence automaticEvidence = new AutomaticEvidence(this);
	final ProofKillcams proofKillcams = new ProofKillcams(automaticEvidence::sendKillcam, this::submit, () -> config.killcamMouse());
	private boolean filmProofs; // Checked once per game tick.
	final NpcKillEvidenceSignals npcKillEvidenceSignals = new NpcKillEvidenceSignals();
	final NpcItemEvidenceSignals npcItemEvidenceSignals = new NpcItemEvidenceSignals();
	final InstallationIdentity installationIdentity = new InstallationIdentity();
	final SavedConnection savedConnection = new SavedConnection();

	@Inject
	Gson gson;

	ScheduledExecutorService executor;
	// The startup retries and the 30s loop, cancelled explicitly on shutdown.
	final List<ScheduledFuture<?>> loopTasks = new ArrayList<>();


	/** Set while the client is coming back from the login screen, so a hop can't be mistaken for it. */
	volatile boolean freshLoginPending;

	final SessionGains sessionGains = new SessionGains();

	// The Doom of Mokhaiotl has no "Your <X> kill count is" line either. Its hiscores count is deep
	// delves (delve 9+) completed, which the game announces after each one as
	//   "Deep delves completed: 893"
	// Package-private for KillCountLineTest.
	// → chat-patterns.json "kc.deep_delves" (ChatPatterns).
	static final String DOOM_BOSS_NAME = "Doom of Mokhaiotl";
	// A successful pickpocket: "You pick the man's pocket." The game's loot tracker reports the pocket
	// as NPC loot in the same tick, so ServerNpcLoot can't tell it from a kill without this line.
	// Same pattern and same-tick rule RuneLite's own loot tracker uses. Package-private for the test.
	// → chat-patterns.json "pickpocket" (ChatPatterns).
	// The Hallowed Sepulchre announces itself in its OWN shape, not the "Your <X> count is: N"
	// one — so agility tiles targeting it need these two lines instead. Both carry a running
	// total we deliberately ignore: like every other chat-driven tile, one line == one credit,
	// so a player who has already looted 4,000 coffins starts an event on zero.
	//
	//   "You have completed Floor 3 of the Hallowed Sepulchre! Total completions: 1,234."
	// Fires once per floor cleared, so a full 1→5 run emits five of these.
	// → chat-patterns.json "sepulchre.floor" (ChatPatterns).
	//   "You have opened the Grand Hallowed Coffin 42 times!" ("1 time!" in the singular)
	// The floor-5 coffin — the only signal that means a COMPLETE run rather than a floor.
	// → chat-patterns.json "sepulchre.coffin" (ChatPatterns).
	// Target names these lines credit, matched against tiles' targetNpcs like any NPC name. The
	// floor line credits BOTH its own floor and the any-floor name, so "complete 20 floors" and
	// "clear floor 5 ten times" are both authorable; creditSepulchre dedups so a tile listing both
	// still counts one.

	// Two more activities that keep a count but announce it in their own shape. Both fire on the
	// ACTION (note the singular forms — "one offering", "1 rumour" — which a query-style report
	// would have no reason to carry), so like every other chat-driven tile: one line, one credit.
	//
	//   "You have completed 42 rumours for the Hunter Guild."
	// → chat-patterns.json "counter.hunter_rumour" (ChatPatterns).
	//   "You have made 7 offerings." / "You have made one offering."
	// Bird's eggs offered at the Woodcutting Guild shrine. The line never names the activity, so
	// this is the one counter here that would misfire if another piece of content ever printed the
	// same sentence — kept because nothing else does today, but that's the risk if it ever breaks.
	// → chat-patterns.json "counter.egg_offering" (ChatPatterns).
	// ("Doom of Mokhaiotl delves" is a game-value counter now — the per-level completion varps, site
	// lib/gameCounters — so the "Delve level: N duration:" line, chat-patterns.json "counter.doom_delve",
	// stays parsed but credits nothing: counting both would double every delve.)

	/** Client tick of the last "You pick the X's pocket" line; ServerNpcLoot in that tick is a pocket. */
	int pickpocketTick = -1;

	// Collection-log unlock chat line, e.g. "New item added to your collection log: Infernal cape".
	// → chat-patterns.json "clog.unlock".
	// The clan's version of the same event: "hyperi0n received a new collection log item: Lost bag
	// (356/1717)". The personal line above only prints when the player has the in-game collection-log
	// notification switched on, so for anyone who doesn't, this is the only sighting the plugin gets.
	// The count tail is optional because it is a clan setting, and the name is captured lazily so an
	// item with a bracket in it survives. Package-private for ClogUnlockLineTest.
	// → chat-patterns.json "clog.clan_broadcast" (ChatPatterns).
	// The clan's pet broadcast, which — unlike the player's own pet line — names it, and lands in the
	// same tick: "Biggie OG has a funny feeling like he's being followed: Dom at 519 levels from Doom
	// of Mokhaiotl." Also the duplicate ("would have been followed") and backpack variants, and the
	// Unsired's ("feels like she's acquired something special: Abyssal orphan"). Only the
	// name is taken: where it came from is the pet catalogue's to answer (explicit local pet observation).
	// Package-private for the pattern test.
	static final Pattern CLAN_PET_BROADCAST_PATTERN = Pattern.compile(
			"^(.{1,20}?) (?:has a funny feeling like (?:he's|she's|they're|he|she|they) (?:being|would have been) followed"
					+ "|feels something weird sneaking into (?:his|her|their) backpack"
					+ "|feels like (?:he's|she's|they've|he has|she has|they have) acquired something special)"
					+ ": (.+?)(?: at ([\\d,]+) (?:completions|killcount|kill count)\\b.*| at [\\d,]+ .*)?\\.?$");

	// Server drop-attribution line, e.g. "Nisbro received a drop: Elder venator fang (Maggot King)".
	// Fired for drops handed out through channels that produce NO loot event — Maggot King's
	// pre-roll uniques spill out beside a corpse that never despawns. Greedy item group so an
	// item name containing parentheses keeps them; the LAST parenthetical is the source. The
	// recipient group is length-bounded (RSNs are ≤12 chars; "You" also fits) so the clan-chat
	// broadcast variant ("... (50,000,000 coins) from Maggot King.") can never contort into a
	// match. Package-private for DropNotificationLineTest.
	// → chat-patterns.json "drop.personal" (ChatPatterns).

	// CLAN broadcast variant of the drop-attribution line, e.g. "Nisbro received a drop:
	// Elder venator fang (50,000,000 coins) from Maggot King." — a fallback signal for the
	// same spill-out drops. Parsed ONLY when the recipient is the local player, so exactly
	// one clan member's plugin acts on it (no duplicate posts) — and unlike the personal
	// line above it doesn't depend on each member's in-game loot-notification setting, only
	// on the clan's broadcast threshold. The "(N coins) from" tail is anchored so item names
	// containing parentheses stay intact. Package-private for DropNotificationLineTest.
	// → chat-patterns.json "drop.clan_broadcast" (ChatPatterns).

	// Chat channels whose TEXT a player authors. The drop-attribution parsing accepts every
	// OTHER channel — the personal line's exact ChatMessageType is unverified in the wild
	// (it renders recolored, and guessing an allowlist wrong silently eats 50m drops), so a
	// denylist is the safe shape: server-sent lines always parse, and the channels a player
	// could type "X received a drop: …" into (spoofing a credit onto X's client — the
	// recipient check alone can't catch that) never do.
	static final Set<ChatMessageType> PLAYER_AUTHORED_CHAT = EnumSet.of(
			PUBLICCHAT,
			MODCHAT,
			AUTOTYPER,
			MODAUTOTYPER,
			PRIVATECHAT,
			MODPRIVATECHAT,
			PRIVATECHATOUT,
			FRIENDSCHAT,
			CLAN_CHAT,
			CLAN_GUEST_CHAT,
			CLAN_GIM_CHAT);
	// The channels the game's own lines arrive on — everything below the drop/clog block parses only these.
	static final Set<ChatMessageType> PARSED_CHAT = EnumSet.of(GAMEMESSAGE,
			SPAM, MESBOX, FRIENDSCHATNOTIFICATION);

	// Chat styling, in BOTH the forms the game uses. RuneLite's <col=…> / <img=…> markup is the
	// familiar one; the other is Jagex's older @tag@ colour codes (@red@, @dre@ …), which now
	// include named ones the game puts inline with the text — a Combat Achievement line arrives as
	// "…combat task: @ach_comp@Phantom Muspah Speed-Chaser." Stripping only the angle-bracket form
	// left that code glued to the front of the task name, so it reached the tile matcher, the
	// Discord title and the wiki link it builds. Neither form is ever content.
	//
	// Deliberately narrow: a code is short and alphanumeric, so an @ in ordinary text needs a
	// second one close behind it to be touched at all — and none of the lines parsed here (kill
	// counts, personal bests, diaries, quests, collection-log unlocks) can carry an @ in a name.
	// Package-visible for ChatTagStripTest.
	static final Pattern CHAT_TAG = Pattern.compile(
			"<[^>]*>|@[A-Za-z0-9_]{1,20}@");

	// Compiled once: these run per chat line, per XP drop and per LMS tick.
	static final Pattern MARKUP_TAG = Pattern.compile("<[^>]*>");

	/** A chat line with its styling removed, ready to parse. Null-safe: an absent line is "". */
	static String stripChatTags(String msg) {
		return msg == null ? "" : CHAT_TAG.matcher(msg).replaceAll("");
	}

	// Combat achievement task completion, e.g.
	// "Congratulations, you've completed an Elite combat task: Whack-a-Mole."
	// Package-visible for CombatTaskLineTest — CA bingo-tile crediting keys off this line.
	// → chat-patterns.json "ca.task" (ChatPatterns).
	// Trailing " (5 points)" appended when the in-game recompletion setting is on.
	static final Pattern CA_TASK_POINTS = Pattern.compile(
			"\\s*\\(\\d+ points?\\)$");
	// Skill level-up, e.g. "Congratulations, you just advanced your Mining level. You are now
	// level 99." Fires exactly once per level gained, so no dedup/baseline needed (unlike CA).
	// Accepts the modern "your" and the older "a/an" phrasing.
	// "Congratulations, you've just advanced your Cooking level. You are now level 99."
	//
	// The apostrophe is the whole story. This read "you just advanced" — which the game has never
	// printed — so the chat fallback matched nothing, ever. It went unnoticed because the test beside
	// it asserted the same invented sentence: written from the same memory as the pattern, so it
	// agreed with the bug rather than with the game. The test now uses the real line.
	// → chat-patterns.json "level.up" (ChatPatterns).

	// Quest-name extraction, ported from RuneLite's ScreenshotPlugin (BSD-2) — the scroll text
	// varies: "You have completed The Corsair Curse!", "'One Small Favour' completed!",
	// "Congratulations! You have defeated the Culinaromancer!" (RFD subquests), and the
	// "kind of"/"completely" phrasings of Hazeel Cult and Rag and Bone Man.
	static final Pattern QUEST_PATTERN_1 = Pattern.compile(
			".+?ve\\.*? (?<verb>been|rebuilt|.+?ed)? ?(?:the )?'?(?<quest>.+?)'?(?: [Qq]uest)?[!.]?$");
	static final Pattern QUEST_PATTERN_2 = Pattern.compile(
			"'?(?<quest>.+?)'?(?: [Qq]uest)? (?<verb>[a-z]\\w+?ed)?(?: f.*?)?[!.]?$");
	static final List<String> RFD_TAGS = List.of("Another Cook", "freed", "defeated", "saved");
	static final List<String> WORD_QUEST_IN_NAME_TAGS = List.of(
			"Another Cook", "Doric", "Heroes", "Legends", "Observatory", "Olaf", "Waterfall");

	// Parsed CA completions waiting one tick so the points varbit has settled before we read them.
	// A queue (not a single slot): one kill can complete several CA tasks in the same tick — the
	// game prints a message per task and we must post every one, not just the last.
	final List<PendingCaTask> pendingCaTasks = new ArrayList<>();
	// Last-known total CA points, baselined at login; used only for tier-clear detection now.
	int lastCaPoints = -1;
	boolean caPointsInitialized;

	@RequiredArgsConstructor
	static final class PendingCaTask {

		final CombatAchievementTier tier;
		final String task;

	}
	// Per-skill real level, so a milestone is detected off the stat event — independent of the in-game
	// "Level-up interface" setting, which decides whether the chat line even carries the level number.
	// announcedLevel (highest level posted or already held, per lowercased skill) dedups a level
	// arriving from both StatChanged and the chat line.
	//
	// Seeded from the live stat table (seedSkillLevels), NOT from whichever XP drop happens to arrive
	// first. See that method for what the lazy version cost.
	final Map<Skill, Integer> lastSkillLevel = new EnumMap<>(Skill.class);
	// Last real-world XP seen per skill, so the "Active now" self-signal fires only on an actual gain —
	// NOT on the burst of StatChanged RuneLite emits for every skill on login/resync (which otherwise
	// mislabels every tracked skill tile as "You"). The first sighting per skill just seeds the baseline.
	final Map<Skill, Integer> lastSkillXp = new EnumMap<>(Skill.class);
	final Map<String, Integer> announcedLevel = new HashMap<>();
	// True from the login screen until the game has sent this account's stat table. Until then the
	// client's levels are placeholders (every skill 1, total 24-ish) and the login burst of StatChanged
	// is the table ARRIVING, not anyone levelling — so nothing announces and nothing is baselined off
	// it. Without this, the seed taken at LOGGED_IN read those placeholders and every existing 99
	// "happened" again on the welcome screen (2026-10-12, a maxed-ish account posted 99 after 99).
	boolean statsUnsettled;
	/** The separate-save / preset world flags the stat baseline was taken on (onWorldChanged); null = unknown. */
	Set<WorldType> statsRealm;
	int statsSettleTicks;
	// Quiet ticks (no stat update) after login before the table counts as arrived. Counted from the
	// LAST update, not from login: a client switching accounts (legacy logins, several on one RuneLite)
	// still holds the previous account's real-looking table, so "hitpoints looks loaded" alone would
	// seed the alt's levels if the new burst landed a tick late.

	// A settled burst of screenshot-worthy facts goes this long after its first: two game ticks, enough for
	// the "moments later" frame to show the floor loot (already down when the loot event fires) and to
	// fold the facts of one kill into one proof.
	// The credit goes first, image-less, this soon (one event's facts together); the screenshot follows.
	// Past this since its credit, a screenshot that still can't go up is given up on: the site has reversed it.

	// ---- Kill-count tiles ----------------------------------------------------------------
	// Lowercased NPC name -> the kill tiles that count it. Rebuilt on each config refresh.




	// Keyed on tileId — coalesces a kill spree into one screenshot + one submission.



	// Counts this client has seen move but the site hasn't confirmed yet, so the sidebar and pinned
	// tiles move on the kill rather than on the poll after the push lands (see OptimisticProgress).
	final OptimisticProgress optimistic = new OptimisticProgress();

    long queuedEvidenceCount(int event, int tile) {
        if (apiClient == null || !apiClient.isConfigured() || apiClient.isAccountPaused() || apiClient.playerToken == null) return 0;
        return optimistic.queuedCount(DiskFiles.fingerprint(apiClient.playerToken), apiClient.getCurrentRsn(),
            event, tile, System.currentTimeMillis());
    }


	/** How many times a never-configured install has been told where to sign in. See SetupNudge. */
	static final String CFG_FIRST_RUN_NUDGES = "firstRunNudges";

	/** Characters marked "Not my account" on this install (AccountOptOut digests). */
	static final String CFG_OPTED_OUT_ACCOUNTS = "optedOutAccounts";

	// The Account Token names whoever set this RuneLite up, not whoever is playing. Every character
	// links by default; these two are the way out for a sibling or a visitor (see AccountOptOut).
	volatile AccountOptOut optedOutAccounts = AccountOptOut.EMPTY;
	/** One account action at a time from the panel; a double click is one request. */
	volatile boolean accountActionRunning;

	// OSRS lets a player change their name in game, without logging out, so the RSN stamped at login
	// can go stale mid-session. Every request would then keep reporting the OLD name (with the right
	// hash), the site would never see the rename, and the next roster sync would split the character
	// into the dead name and a stranger holding the new one. Re-read it every few ticks.
	static final int NAME_CHECK_TICKS = 10;
	int nameCheckCountdown = NAME_CHECK_TICKS;
	// Last seen HELD quantities (itemId → total across inventory + worn equipment). Null until
	// the first snapshot after login/config load, so the baseline never counts as a gain. Worn
	// items are folded in so equipping/unequipping — which just moves an item between the two
	// containers — nets zero and is never miscounted as a gain (RuneLite fires a separate
	// ItemContainerChanged for each container on an equip; diffing them independently reads the
	// unequip as a +1). The diff is coalesced to onGameTick so both containers have settled.
	Map<Integer, Integer> lastHeldItemCounts;
	// Item ids worn at the last game tick, so inventory-diff loot can tell an unequip from a reward.
	Set<Integer> lastWornItemIds = emptySet();
	// Set when INV or WORN changes; drained on the next onGameTick so equip/unequip (which touches
	// both containers in one tick) is evaluated once, after both have updated.
	boolean heldItemsDirty;

	/** Drop the held-item baseline, so the next snapshot re-seeds instead of reading it all as a gain. */
	void forgetHeldItems() {
		lastHeldItemCounts = null;
		heldItemsDirty = false;
	}

	// Ground "Take" guard: picking your own drop back up looks like a gain. Skip crediting
	// gains that land within a couple of ticks of a Take click.
	volatile int lastGroundTakeTick = -10;
	// Telegrab guard: same idea, but the projectile takes several ticks to deliver the
	// item, so the window is wider.
	volatile int lastTelegrabTick = -20;
	// Trade/bank items can land in the inventory on the same tick their interface closes —
	// remember the close so those gains stay suppressed too.
	volatile int lastSuppressCloseTick = -10;
	// Storage guard: emptying a fish barrel / log basket / coal bag / gem bag / herb sack (or taking
	// out of any item container) puts items in the inventory that were already gathered — and since
	// "Fill" moves them back, counting it would let the same fish complete a tile forever. Only items
	// straight from the source count; anything out of storage is a move.
	volatile int lastStorageMoveTick = -10;

	// Our overlays sit out the frame a proof is captured from (the site stamps the facts instead).



	/** Identity has been stamped for the current login; reset on logout or credential changes. */
	volatile boolean identityStamped;
	protected void startUp() {
		budgetPilot = new BudgetPilotController(apiClient, apiClient.interactiveExecutor(),
			() -> config.recordAttempts(), () -> config.killcams(), () -> config.killcamMouse());
		budgetPilot.healthFrom(npcManager::getHealth);
		budgetPilot.listen(new BudgetPilotController.Listener() {
			@Override public void started() {
				announce(BannerSoundService.BingoCue.ATTEMPT_START, "Your attempt has started. Everything you use is counted.");
			}
			@Override public void stopped(String why) {
				announce(BannerSoundService.BingoCue.ATTEMPT_STOPPED, why);
			}
			@Override public void timeNearlyUp() {
				announce(BannerSoundService.BingoCue.TIME_NEARLY_UP, "10 minutes left for your Lower the Better attempts.");
			}
			@Override public void counted(BudgetPilotController.KillResult kill) { clientThread.invokeLater(() -> showReceipt(kill)); }
		});
		// Every chat parser reads its line shape from here — before anything can see a chat line.
		ChatPatterns.loadDefaults(gson);
		OffThread.bindClientThread(client::isClientThread);
		// WHERE THIS PLUGIN IS ALLOWED TO TOUCH DISK, resolved once and handed out.
		//
		// `getPluginDirectory()` is protected on Plugin, so this class is the only one that can ask
		// for it — the services that actually read and write get handed the Filepath rather than
		// reaching for RuneLite.RUNELITE_DIR themselves, which is the whole point of the sandbox.
		//
		// A failure here is not fatal: each service treats a null root as "disabled" and the rest of
		// the plugin — overlay, tracking, submissions over the network — never touches disk at all.
		try {
			var pluginDir = getPluginDirectory();
			installationIdentity.setDirectory(pluginDir.join("identity"));
			apiClient.setInstallationIdentity(installationIdentity);
			savedConnection.setDirectory(pluginDir.join("connection"));
			apiClient.savedConnection = savedConnection;
			pendingSubmissionStore.setRoot(pluginDir);
		} catch (IOException | RuntimeException e) {
			log.warn("No plugin directory", e);
		}

		// The stat table as it stands right now, before any XP arrives. A plugin started mid-session
		// — every reload during development, every enable from the sidebar — has no other chance to
		// learn it, and what it doesn't know it mistakes for a level-up that already happened.
		seedSkillLevels();
		overlayManager.add(clogBanner);
		startScreen();
		startHunts();
        if (budgetPilot != null) {
            budgetValueOverlay = new BudgetValueOverlay(this);
            overlayManager.add(budgetValueOverlay);
        }
		tileTracker.setQueued(this::queuedEvidenceCount);
		tileTracker.setBoards(Collections::emptyList, this::sendChatMessage);
		// A finished pin shows "Done" for the linger, then comes down — and the panel's pin list follows.
		tileTracker.setDoneHooks(
			id -> later(() -> safely("tileTracker", () -> tileTracker.refresh(id)), TileTracker.DONE_LINGER_MS + 1_000),
			this::boardChanged);
		tileTracker.setOnePanel(config.trackerOnePanel());
		tileTracker.startUp();

		// Mount the always-on progress sidebar in the RuneLite toolbar.
		sidebarNavButton = NavigationButton.builder()
				.tooltip("Soulrend progress")
				.icon(ImageUtil.loadImageResource(getClass(), "/com/soulrend/sidebar_icon.png"))
				.priority(7)
				.panel(sidebarPanel)
				.build();
		clientToolbar.addNavigation(sidebarNavButton);

		executor = Executors.newSingleThreadScheduledExecutor();
        liveRefreshQueued.set(false);
		pushSocket = new PushSocket(apiClient, executor, gson, this::onPush);
		migrateSettings();
		configureApiClient();
		submit(this::shareConnection);
		optedOutAccounts = AccountOptOut.parse(cfgGet(CFG_OPTED_OUT_ACCOUNTS));
		// Undecided until the first stamp (see the logout reset): closed if anything is opted out.
		apiClient.setAccountPaused(!optedOutAccounts.isEmpty());

		// Keep login transitions for the in-game pinned tracker.
		freshLoginPending = client.getGameState() == GameState.LOGIN_SCREEN;
		if (!loggedIn()) unsettleStats();


		// Initial config fetch. If the plugin was enabled mid-session (already logged in),
		// Native identity sync starts immediately when enabled mid-session.
		if (loggedIn()) executor.submit(this::stampIdentityAndGreet);
		else repaintSidebar();
		// Retry any pending submissions from a previous session
		loopTasks.add(executor.schedule(() -> safely("initial retry", this::retryPendingSubmissions), 3, TimeUnit.SECONDS));
		// Pins restored from last session fill in now rather than on the first 30s tick.
		loopTasks.add(executor.schedule(() -> safely("tileTracker", tileTracker::poll), 5, TimeUnit.SECONDS));

		// Never replay missed maintenance ticks after a slow HTTP read/upload.
		// Live invalidations and capture-triggered flushes keep their own cadence.
		loopTasks.add(scheduleMaintenance(executor, () -> {
			safely("tileTracker", tileTracker::poll);
			safely("retryPendingSubmissions", this::retryPendingSubmissions);
		}, 30, TimeUnit.SECONDS));
	}


    /** Delay maintenance until a full interval after completion, not a backlog of overdue ticks. */
    static ScheduledFuture<?> scheduleMaintenance(ScheduledExecutorService executor, Runnable task,
                                                  long interval, TimeUnit unit) {
        return executor.scheduleWithFixedDelay(task, interval, interval, unit);
    }

	/**
	 * Runs a periodic task and swallows any RuntimeException so that one bad
	 * tick doesn't cancel future scheduled maintenance.
	 */
	void safely(String name, Runnable task) {
		try {
			task.run();
		} catch (Exception e) {
			// The type too: several JDK exceptions carry no message, and "threw: null" said nothing.
			log.warn("Task {} failed ({})", name, e.getClass().getSimpleName());
		}
	}

	static long now() {
		return System.currentTimeMillis();
	}

	boolean loggedIn() {
		return client.getGameState() == GameState.LOGGED_IN;
	}

	/** Whether the executor is up — it only exists between startUp and shutDown. */
	boolean execLive() {
		return executor != null && !executor.isShutdown();
	}

	/** Run {@code task} on the executor, if it is up. */
	void submit(Runnable task) {
		var ex = executor;
		if (ex != null && !ex.isShutdown()) ex.submit(task);
	}

	/** Run {@code task} on the executor in {@code ms}, if it is up; null when it isn't. */
	ScheduledFuture<?> later(Runnable task, long ms) {
		return execLive() ? executor.schedule(task, ms, TimeUnit.MILLISECONDS) : null;
	}

	static void cancel(ScheduledFuture<?> task) {
		if (task != null) task.cancel(false);
	}

	/** Cancel every task this plugin scheduled, before the executor itself is shut down. */
	void cancelScheduledTasks() {
		for (var task : loopTasks) cancel(task);
		loopTasks.clear();
	}

	String cfgGet(String key) {
		return configManager.getConfiguration(SoulrendBuild.CONFIG_GROUP, key);
	}

	void cfgSet(String key, String value) {
		configManager.setConfiguration(SoulrendBuild.CONFIG_GROUP, key, value);
	}

	/**
	 * A per-account config key. NOT "name:rsn": RuneLite's ConfigManager refuses any key containing a
	 * colon (a bare IllegalArgumentException), so every per-account write built that way failed —
	 * the personal-best import re-ran every 30s forever, and clog/PB sync state never survived a
	 * login. Nothing was ever stored under the old form, so there is nothing to migrate.
	 */
	static String accountKey(String name, String account) {
		return name + "_" + (account == null ? "" : account.replace(':', '_'));
	}


	protected void shutDown() {
		stopHunts();
		var pilot = budgetPilot;
		budgetPilot = null;
		if (pilot != null) pilot.switchedOff();
		bingoCompletions.clear();
		automaticEvidence.clear();
		filmProofs = false;
		proofKillcams.stop();
		npcKillEvidenceSignals.clear();
		npcItemEvidenceSignals.clear();
		eventStarts.stop();
		sessionGains.reset();
		overlayManager.remove(clogBanner);
		stopScreen();
        if (budgetValueOverlay != null) {
            overlayManager.remove(budgetValueOverlay);
            budgetValueOverlay = null;
        }
		tileTracker.shutDown();
		if (sidebarNavButton != null) {
			clientToolbar.removeNavigation(sidebarNavButton);
			sidebarNavButton = null;
		}
		// Its timers (countdowns, auto-refresh) must not outlive the plugin; the panel is a singleton.
		if (sidebarPanel != null) invokeLater(sidebarPanel::onDeactivate);
		bannerSound.shutdown();

		if (sidebarPanel != null) sidebarPanel.cancelSignIn();
		cancelScheduledTasks();
		if (pushSocket != null) pushSocket.scope(null);
		if (executor != null) {
			executor.shutdownNow();
			executor = null;
		}
		pendingPet = null;
		forgetHeldItems();
		optimistic.reset();
	}

	/**
	 * Record every skill's real level as the session's starting point.
	 *
	 * <p>WHAT THIS FIXES. The baseline used to be taken lazily: the first StatChanged for a skill was
	 * treated as "where they started" and discarded. That is right at login, when a burst of events
	 * arrives for skills nobody just trained — and wrong every other time the map is empty, because
	 * then the first XP drop is a real one. Start the plugin mid-session and the next level a player
	 * gains is read as their starting level and thrown away.</p>
	 *
	 * <p>Which is exactly what a 99 is: one XP drop, once. Reload the plugin at 98, cook one more
	 * fish, and the announcement is gone — silently, and with the skill marked announced, so the
	 * chat line can't rescue it either. A once-per-account moment, lost to a plugin restart.</p>
	 *
	 * <p>Reading the table up front removes the guess. Skills already at 99 are marked announced (they
	 * were 99 before we were watching); anything that rises from here is a real level-up.</p>
	 */
	void seedSkillLevels() {
		clientThread.invokeLater(() -> {
			if (!loggedIn() || !statTableLoaded()) return;
			lastSkillLevel.clear();
			announcedLevel.clear();
			for (var skill : Skill.values()) {
				int level = client.getRealSkillLevel(skill);
				if (level <= 0) continue; // not populated yet — the next StatChanged baselines it the old way
				lastSkillLevel.put(skill, level);
                if (!statsUnsettled && !statsAreArtificial() && apiClient != null && !apiClient.isAccountPaused())
                    sessionGains.skill(getLocalPlayerName(), apiClient.playerToken, skill.getName(), client.getSkillExperience(skill));
				announcedLevel.put(skill.getName().toLowerCase(), level);
			}
		});
	}

	/**
	 * Whether the client holds this account's real stat table rather than the placeholder it shows
	 * before the game sends it. Hitpoints starts at 10 on every account, so anything under it means
	 * the table hasn't arrived.
	 */
	boolean statTableLoaded() {
		return client.getRealSkillLevel(Skill.HITPOINTS) >= 10;
	}

	/** Back at the login screen (or starting there): the next stat burst is a table arriving. */
	void unsettleStats() {
		sessionGains.reset();
		statsUnsettled = true;
		statsSettleTicks = 0;
		lastSkillLevel.clear();
		lastSkillXp.clear();
		announcedLevel.clear();
	}

	/**
	 * Once the login burst is over, take the table as the session's starting point: existing 99s
	 * marked announced, the total baselined. From here a rise is a real level-up.
	 */
	void maybeSettleStats() {
		if (!statsUnsettled || !loggedIn() || ++statsSettleTicks < 3 /* STATS_SETTLE_TICKS */ || !statTableLoaded()) return;
		statsUnsettled = false;
		seedSkillLevels();
	}

	@Subscribe
	void onOverlayMenuClicked(OverlayMenuClicked event) {
		// Every plugin's overlay menu clicks arrive here; only our own Unpin entries are ours to act on.
		if (tileTracker.unpinFrom(event.getOverlay(), event.getEntry().getOption())) repaintSidebar();
	}

	/**
	 * Skill 99s + total-level milestones, detected off StatChanged so they fire regardless of the
	 * in-game "Level-up interface" setting. (We also parse the level-up chat line, but that only
	 * carries the level number when the popup is disabled — with it on, the default, nothing matched,
	 * so 99s/totals silently never posted.) Each skill is baselined on its first event of the session
	 * (login), so pre-existing 99s and the starting total don't announce; handleTotalMilestone's own
	 * baseline guards the total the same way.
	 */
	@Subscribe
	void onStatChanged(StatChanged event) {
		var skill = event.getSkill();
		if (skill == null) return;
		// Preset / alt-save worlds (PvP Arena, Leagues, Deadman, LMS, …) report levels/XP that aren't the
		// player's real progression — never push their XP, and never notify off them unless the site
		// sent that mode its own level rules (a hop between saves re-baselines, onWorldChanged).
		if (statsAreArtificial()) {
			return;
		}
		// Real-time skill-XP push (debounced), so skill-XP tiles move without waiting on the hourly
		// hiscores cron — mirrors the boss-KC push. Runs regardless of the level-up notifier toggle;
		// hiscores stays the source of truth (server keeps max(hiscores, pushed) and reconciles).
		// A real gain (XP rose) vs the login/resync baseline burst — only the former marks the tile "You".
		var name = skill.getName();
		int xp = event.getXp();
		if (!statsUnsettled && loggedIn() && apiClient != null && !apiClient.isAccountPaused()) {
			sessionGains.skill(getLocalPlayerName(), apiClient.playerToken, name, xp);
		}
		var prevXp = lastSkillXp.put(skill, xp);
		var realGain = prevXp != null && xp > prevXp;
		if (realGain) {
			if (!statsUnsettled && loggedIn() && config != null && config.automaticEvidence()) {
				automaticEvidence.observeSkill(skill.getName(), client.getTickCount());
				automaticEvidence.observeDuplicateSkill(skill.getName());
			}
		}

		if (statsUnsettled) statsSettleTicks = 0;
	}



	@Provides
	SoulrendConfig provideConfig(ConfigManager configManager) {
		return configManager.getConfig(SoulrendConfig.class);
	}

	/**
	 * Data source for the progress sidebar — the single wiring seam between the panel and its data.
	 *
	 * <p>One {@link SoulrendSidebarDataSource} over the config THIS plugin already polls, so rendering the
	 * board costs no extra request. It used to sit under a federation layer that fanned several sites
	 * out; one Soulrend now serves every clan, so the clans a member can switch between arrive in that
	 * same config response ({@code clans[]}) and the switch is an address, not a second data source.
	 * Offline (signed out) it resolves to the empty state.</p>
	 */
	@Provides
	@Singleton
	SoulrendSidebarDataSource provideSidebarDataSource(BingoApiClient apiClient, ScheduledExecutorService sharedExecutor) {
		// Take the (singleton) client as a PARAMETER, not this.field: Guice can invoke this provider to
		// satisfy the sidebarPanel dependency BEFORE the plugin's own @Inject fields are populated, so
		// reading this.apiClient here would NPE and the whole plugin would fail to load. The param is
		// resolved (and the singleton constructed) by Guice first, so it's non-null; the config/stat
		// method references bind lazily and are only invoked at fetch time. The executor is RuneLite's
		// shared client-lifetime scheduler (NOT this.executor, which only exists between startUp/shutDown).
		// Kept in the signature because the sidebar's device sign-in still paces its poll on it.
		var delegate = new SoulrendSidebarDataSource(apiClient);
		// Bind the plugin after construction; sidebar actions run after injection.
		delegate.setPlugin(this);
		return delegate;
	}

	static final Set<String> INTERNAL_STATE_KEYS = Set.of(CFG_FIRST_RUN_NUDGES, "screenshotsOnByDefault", "boardOffByDefault",
			EventStartAnnouncer.MEMORY_KEY);
	// Per-RSN state keys are stored as "<prefix>:<rsn>".
	static final List<String> INTERNAL_STATE_PREFIXES = List.of(
			WelcomeBack.KEY, "vestigeRolls:", "pbSyncState:", "pbImportedFromRuneLite:");

	static boolean isInternalStateKey(String key) {
		return key != null && (INTERNAL_STATE_KEYS.contains(key) || INTERNAL_STATE_PREFIXES.stream().anyMatch(key::startsWith));
	}

	@Subscribe
	void onConfigChanged(ConfigChanged event) {
		if (!SoulrendBuild.CONFIG_GROUP.equals(event.getGroup())) return;
		var key = event.getKey();
		if ("playerToken".equals(key)) {
			var pilot = budgetPilot;
			if (pilot != null) pilot.switchedOff();
		}
		// The plugin's own bookkeeping (recap counters, sync state, nudges) is persisted from the
		// client thread, often several keys at once — none of it changes what the site sends back.
		if (isInternalStateKey(key)) return;
		if ("playerToken".equals(key)) bindEvidenceToSession();
        if (Set.of("companionTheme", "companionMotion").contains(key)) {
            if (sidebarPanel != null) invokeLater(sidebarPanel::companionPreferencesChanged);
            return;
        }
		if ("playerToken".equals(key) || "automaticEvidence".equals(key) || EvidenceConsent.KEY.equals(key)) {
            pendingPet = null;
            npcKillEvidenceSignals.clear();
            npcItemEvidenceSignals.clear();
            automaticEvidence.clear();
        }
        // Rotate the durable consent generation before any re-enable can replay old screenshots.
        if ("automaticEvidence".equals(key) && !config.automaticEvidence()) {
            String token = config.playerToken();
            if (EvidenceConsent.reviewed(token, cfgGet(EvidenceConsent.KEY))) {
                String marker = EvidenceConsent.freshMarker(token);
                cfgSet(EvidenceConsent.KEY, marker);
                String session = DiskFiles.fingerprint(token);
                submit(() -> pruneCurrentEvidence(session));
            }
        }
        if ("playerToken".equals(key) && !Objects.equals(event.getOldValue(), event.getNewValue())) {
            String oldSession = DiskFiles.fingerprint(event.getOldValue());
            submit(() -> pendingSubmissionStore.discardUnauthorized(oldSession, null));
            submit(this::shareConnection);
        }
        if (EvidenceConsent.KEY.equals(key)) {
            String session = DiskFiles.fingerprint(config.playerToken());
            submit(() -> pruneCurrentEvidence(session));
        }
		if ("playerToken".equals(key)) {
            sessionGains.reset();
            if (pushSocket != null) pushSocket.scope(null);
            bingoCompletions.clear();
        }
		configureApiClient();
		if ("trackerOnePanel".equals(key)) tileTracker.setOnePanel(config.trackerOnePanel());
		// Setting the Account Token is a deliberate one-shot edit — a paste, or the
		// sign-in flow storing the token — not the rapid churn the debounce exists to coalesce.
		// Waiting on it left the sidebar looking dead for up to its next timer tick: the token
		// was live, the cache filled ~1s later, but the panel only repaints on its own timer. Fetch
		// now and poke the panel when it lands.
		if ("playerToken".equals(key)) refreshNowAndRepaint();

		// Setup pasted mid-session (the typical first install: enable the plugin while
		// logged in, then sign in or paste the Account Token): stamp the RSN/account hash and
		// refresh identity now, since no LOGGED_IN transition will fire to do it. The single-threaded executor runs this
		// before the debounced refresh, so that refresh already carries the headers.
		if ("playerToken".equals(key) && loggedIn() && execLive()) {
			setupWarned = false; // re-evaluate setup after a token edit
			submit(this::stampIdentityAndGreet);
		}
	}


	@Subscribe
	void onWidgetClosed(WidgetClosed event) {
		// Gain tiles: trade/bank items can land the tick their interface closes — keep those
		// inventory changes suppressed (see onItemContainerChanged).
		int g = event.getGroupId();
		for (int id : MOVE_INTERFACES) if (g == id) lastSuppressCloseTick = client.getTickCount();
	}

	/** Interfaces whose item flows are moves, not gathering: bank, deposit box, GE, trade, seed vault. */
	static final int[] MOVE_INTERFACES = {
		InterfaceID.BANKMAIN, InterfaceID.BANK_DEPOSITBOX, InterfaceID.GE_OFFERS, InterfaceID.GE_COLLECT,
		InterfaceID.TRADEMAIN, InterfaceID.TRADECONFIRM, InterfaceID.SEED_VAULT,
	};

	/**
	 * World hop — re-read whether we're on a seasonal world. Login already stamps it, but hopping
	 * between a main and a league world mid-session doesn't go through login, and the direction that
	 * matters most is hopping OFF: without this, main-game drops would keep posting to the Leagues
	 * channel for the rest of the session.
	 */
	@Subscribe
	void onWorldChanged(WorldChanged event) {
		var pilot = budgetPilot;
		if (pilot != null) pilot.hopped();
		// Hopping between the main game and a separate save swaps the whole stat table: baseline
		// again, or one character's levels would read as the other's level-ups.
		var realm = EnumSet.noneOf(WorldType.class);
		var w = client.getWorldType();
		if (w != null) {
			realm.addAll(w);
			realm.retainAll(ARTIFICIAL_WORLDS);
		}
		if (!realm.equals(statsRealm)) {
			statsRealm = realm;
			unsettleStats();
		}
	}

	/** Depth-first over every child set, each widget once. */
	static void walk(Widget root, Consumer<Widget> visit) {
		walk(root, visit, newSetFromMap(new IdentityHashMap<>()));
	}

	static void walk(Widget w, Consumer<Widget> visit, Set<Widget> seen) {
		if (w == null || !seen.add(w)) return;
		visit.accept(w);
		for (Widget[] kids : new Widget[][]{w.getChildren(), w.getDynamicChildren(), w.getStaticChildren(), w.getNestedChildren()}) {
			if (kids != null) for (var k : kids) walk(k, visit, seen);
		}
	}

	/** Everything about the bingo that is drawn inside the game, besides the popups. */
	private void startScreen() {
		clogBanner.bingoCards.chatbox = line -> sendChatMessage(ChatPalette.Tone.DONE, line);
		boardOverlay = new BoardOverlay(client, config, teamScreen, tileIcons, tooltipManager);
		celebration = new CelebrationOverlay(client, config, fight,
			() -> bannerSound.playBingoCue(BannerSoundService.BingoCue.CHEER));
		neededItems = new NeededItems(client, config, itemManager, teamScreen::needed,
			item -> announce(BannerSoundService.BingoCue.NEEDED_ITEM, "Needed for your bingo: " + item + "."));
		for (var overlay : List.of(boardOverlay, celebration, neededItems.onGround, neededItems.inBag)) overlayManager.add(overlay);
	}

	private void stopScreen() {
		if (boardOverlay == null) return;
		for (var overlay : List.of(boardOverlay, celebration, neededItems.onGround, neededItems.inBag)) overlayManager.remove(overlay);
		boardOverlay = null;
		celebration = null;
		neededItems = null;
		teamScreen.clear();
	}

	@Subscribe
	void onItemSpawned(ItemSpawned event) {
		if (neededItems != null) neededItems.spawned(event.getTile(), event.getItem());
	}

	@Subscribe
	void onItemDespawned(ItemDespawned event) {
		if (neededItems != null) neededItems.despawned(event.getItem());
		var pilot = budgetPilot;
		if (pilot != null && event.getItem().getOwnership() == TileItem.OWNERSHIP_SELF)
			pilot.ownItemLeftGround(event.getItem().getId(), event.getItem().getQuantity());
	}

	private void startHunts() {
		var client = new HuntClient(apiClient, apiClient.interactiveExecutor(), clientThread::invokeLater);
		client.setGames(List.of(new HideSeekGame(this.client, client),
			new PropHuntGame(this.client, client, clientThread::invokeLater, this::namesOnPlayers)));
		huntCamera = new HuntSpotCamera(this.client, clientThread::invokeLater, this::onEvidenceFrame);
		client.setCamera(huntCamera);
		huntOverlay = new HuntOverlay(client);
		overlayManager.add(huntOverlay);
		huntMoments = new HuntMomentOverlay(client, this::huntNews);
		overlayManager.add(huntMoments);
		HuntSpotCamera camera = huntCamera;
		huntAreas = List.of(new HuntAreaOverlay(this.client, () -> camera.busy() ? null : client.round(), false), new HuntAreaOverlay(this.client, client::round, true));
		huntAreas.forEach(overlayManager::add);
		hooks.registerRenderableDrawListener(huntDraw);
		hunts = client;
	}

	/** RuneLite's own Player Indicators marks other players with a name or a tile. Only reads its settings. */
	private boolean namesOnPlayers() {
		if (pluginManager.getPlugins().stream().noneMatch(plugin -> plugin instanceof PlayerIndicatorsPlugin
			&& pluginManager.isPluginEnabled(plugin))) return false;
		return marksPlayers(configManager.getConfig(PlayerIndicatorsConfig.class));
	}

	static boolean marksPlayers(PlayerIndicatorsConfig config) {
		return (config.playerNamePosition() != PlayerNameLocation.DISABLED || config.drawTiles() || config.drawMinimapNames())
			&& java.util.stream.Stream.of(config.highlightPartyMembers(), config.highlightFriends(), config.highlightFriendsChat(),
				config.highlightTeamMembers(), config.highlightClanMembers(), config.highlightOthers())
				.anyMatch(PlayerIndicatorsConfig.HighlightSetting.ENABLED::equals);
	}

	private void huntNews(HuntNews news) {
		announce(news.kind.cue, news.chat());
		var round = hunts == null ? null : hunts.round();
		var card = round == null ? null : news.card(com.soulrend.overhaul.EventType.of(round.event.type));
		if (card == null) return;
		clogBanner.bingoCards.clearKey(card.key);
		clogBanner.bingoCards.offer(card);
	}

	/** A sound with the chat line that says what it means. Without sound the line still comes; small news has neither. */
	private void announce(BannerSoundService.BingoCue cue, String line) {
		bannerSound.playBingoCue(cue);
		if (line != null && cue.wanted(config)) sendChatMessage(ChatPalette.Tone.DONE, line);
	}

	private void stopHunts() {
		var current = hunts;
		hunts = null;
		huntCamera = null;
		if (current == null) return;
		hooks.unregisterRenderableDrawListener(huntDraw);
		overlayManager.remove(huntOverlay);
		overlayManager.remove(huntMoments);
		huntAreas.forEach(overlayManager::remove);
		clientThread.invokeLater(current::end);
	}

	@Subscribe
	void onClientTick(ClientTick event) {
		var current = hunts;
		if (current != null) current.clientTick();
		var pilot = budgetPilot;
		if (pilot != null && loggedIn()) pilot.clientTick(client);
		if (loggedIn()) proofKillcams.clientTick(client, filmProofs);
	}

	@Subscribe
	void onMenuOpened(MenuOpened event) {
		var current = hunts;
		if (current != null) current.menuOpened(event.getMenuEntries());
	}

	@Subscribe
	void onActorDeath(ActorDeath event) {
		if (event.getActor() instanceof NPC) proofKillcams.died(client, (NPC) event.getActor());
		var pilot = budgetPilot;
		if (pilot == null) return;
		if (event.getActor() == client.getLocalPlayer()) pilot.died();
		else if (event.getActor() instanceof NPC) pilot.npcDied((NPC) event.getActor(), client.getTickCount(), client.getGameCycle());
	}

	@Subscribe
	void onHitsplatApplied(HitsplatApplied event) {
		if (event.getHitsplat().isMine()) fight.hit(now());
		var pilot = budgetPilot;
		proofKillcams.hit(event.getActor(), event.getHitsplat(), client.getGameCycle());
		if (pilot != null) pilot.hitsplat(client, event.getActor(), event.getHitsplat());
	}

	@Subscribe
	void onGameTick(GameTick event) {
		var pilot = budgetPilot;
		// Walking into a new area shows "Loading" for a moment; the attempt goes on.
		if (pilot != null && (loggedIn() || client.getGameState() == GameState.LOADING)) pilot.tick(client);
		filmProofs = loggedIn() && automaticEvidence.wantsKillcams();
		proofKillcams.gameTick(client);
		var round = hunts;
		if (round != null && loggedIn()) round.tick(client.getWorld(), client.getLocalPlayer().getWorldLocation());
		automaticEvidence.finishCombatTick(client.getTickCount());
		automaticEvidence.finishDuplicateTick(client.getTickCount());
		automaticEvidence.checkTrackingHealth();
		lastWornItemIds = wornItemIds();
		// Fallback only when RuneLite did not supply the canonical server NPC-loot event.
		for (Runnable fallback : npcKillEvidenceSignals.expire(client.getTickCount())) fallback.run();
		for (Runnable fallback : npcItemEvidenceSignals.expire(client.getTickCount())) fallback.run();
		maybeSettleStats();
		maybeStampIdentityOnTick();
		if (--nameCheckCountdown <= 0) {
			nameCheckCountdown = NAME_CHECK_TICKS;
			restampIfRenamed();
		}
		// Baseline CA points once after login (before any completion) so we can tell first
		// completions (points rise) from recompletions (points unchanged).
		if (!caPointsInitialized && loggedIn() && !statsAreArtificial()) {
			int p = client.getVarbitValue(VarbitID.CA_POINTS);
			if (p > 0 || client.getVarbitValue(VarbitID.CA_THRESHOLD_EASY) > 0) {
				lastCaPoints = p;
				caPointsInitialized = true;
			}
		}
		if (!pendingCaTasks.isEmpty()) {
			var batch = new ArrayList<>(pendingCaTasks);
			pendingCaTasks.clear();
			handleCombatAchievements(batch);
		}
		// Gain tiles: diff held items (inventory + worn) once per tick, after any equip/unequip
		// has updated both containers, so a gear move never reads as a gain.
		if (heldItemsDirty) {
			heldItemsDirty = false;
			updateHeldItemGains();
		}
		namePetFromSurroundings();
	}

	/** Re-evaluate push scope from the executor. */
	void pushSoon() {
		submit(() -> safely("push", this::syncPush));
	}

	@Subscribe
	void onGameStateChanged(GameStateChanged event) {
		var pilot = budgetPilot;
		if (pilot != null) {
			if (event.getGameState() == GameState.LOGIN_SCREEN) pilot.loggedOut();
			else if (event.getGameState() == GameState.HOPPING) pilot.hopped();
			else if (event.getGameState() == GameState.CONNECTION_LOST) pilot.connectionLost();
		}
		// Game-value counters: a loading zone pauses reads (same account, values persist); leaving the
		// session forgets the baselines — the next account's balances are not this one's.
		var gs = event.getGameState();
		boolean on = gs == GameState.LOGGED_IN, off = gs == GameState.LOGIN_SCREEN, hop = gs == GameState.HOPPING;
		if (!on) automaticEvidence.clearCombatObservations();
		if (off || hop) proofKillcams.stop();
		if (off && hunts != null) hunts.end();
		if (off) {
			if (pushSocket != null) pushSocket.scope(null);
			bingoCompletions.clear();
			clogBanner.clear();
			lastCaPoints = -1;
			caPointsInitialized = false;
			pendingCaTasks.clear();
		}
		if (on) pushSoon();
		if (off || hop) fight.stop();
		// The game tells about everything on the ground again after loading.
		if (!on && neededItems != null) neededItems.clear();
		if (gs == GameState.LOADING) {
			automaticEvidence.clearActivityObservations();
		} else if (off || hop || gs == GameState.CONNECTION_LOST) {
			pendingPet = null;
			automaticEvidence.clear();
			automaticEvidence.clearSkillObservations();
			automaticEvidence.clearActivityObservations();
			npcKillEvidenceSignals.clear();
			npcItemEvidenceSignals.clear();
			sessionGains.reset();
			// The tile rules are gone now. Without a new stamp they came back only with the next half-minute
			// round, and every drop and kill until then was lost.
			identityStamped = false;
		}
		// Refresh the in-game tracker only on a real login, not on loading zones or hops.
		if (on && freshLoginPending) {
			freshLoginPending = false;
			repaintSidebar(); // "Track on screen" is in-game only
		}
		// Re-read on every login: the levels belong to the account that just logged in, and the
		// previous one's are worse than nothing (a 99 on the alt reads as a 99 already announced).
		// A hop waits for maybeSettleStats: LOGGED_IN can still expose the old world's table.
		if (on && !statsUnsettled) seedSkillLevels();
		if (on && !identityStamped) {
			// The name and account hash aren't populated at this transition. onGameTick stamps on the
			// first tick that has both, usually the next one, instead of a blind three-second wait.
			identityStampPending = true;
			identityWaitTicks = 0;
		} else if (off || hop) {
			forgetHeldItems();
			// The destination sends a fresh table. Until its burst settles, restoring the real
			// account after PvP Arena must not look like dozens of level-ups.
			if (hop) unsettleStats();
		}
		if (off) {
			// The next account may be on another team: its gains don't build on this one's counts.
			optimistic.reset();
			// The next account's stats haven't been sent yet; what the client holds until then is
			// either a placeholder or the previous account's.
			unsettleStats();
			identityStamped = false;
			identityStampPending = false;
			tileTracker.forAccount(-1);
			repaintSidebar(); // drop "Track on screen" with the session
			// Back at the login screen: the next LOGGED_IN really is a new session, and until it
			// arrives we don't have one at all.
			freshLoginPending = true;
			identityStampRetries = 0;
			// Progress is per ACCOUNT: the next login may be an alt, whose quest points are not
			// this one's — so the diff starts from nothing again.
			// Next login gets its one line back: "it ran and agreed with the site" is worth saying
			// once per session, and only once.
			// "Already announced" is per account: an alt's first of the same task or quest is news.
			// Re-evaluate setup + linking for the next account that logs in.
			setupWarned = false;
			// Diagnostics start fresh per account: re-log suppressions and one tracking summary.
			// Clear the RSN + account hash so we don't keep stamping the previous account
			// onto requests that fire before the next login completes.
			apiClient.setCurrentRsn(null);
			apiClient.setAccountHash(-1L);
			// FAIL CLOSED until the next character is known. Whoever logs in (or comes back from a
			// hop) is undecided for the few seconds before stampIdentityAndGreet can read their name
			// and hash — and drops, deaths and chat posts fire in that window. If this install has
			// marked any character Not my account, send nothing until the stamp has said which.
			apiClient.setAccountPaused(!optedOutAccounts.isEmpty());
			// Re-seed the team-completion baseline on the next login: while logged out a teammate
			// may finish tiles, and those shouldn't fire a completion banner when you come back —
			// only tiles completed while you're actually online should. Clearing the baseline makes
			// the first refresh after login silently absorb whatever's already done.
			// Logged out: claims and roster sync need a character in game, so redraw now rather than
			// leaving their buttons up until the panel's next 15s poll.
			repaintSidebar();
		}
	}

	/**
	 * Stamp the API client with the current RSN + account hash so server-side resolution
	 * can scope per-user tokens to the right clan_member and auto-verify the account on
	 * play, then fire the login-time round-trips (config, hello, admin probe). Runs on the
	 * executor. Called on the LOGGED_IN transition, and again from startUp/onConfigChanged
	 * when the plugin is enabled or configured mid-session — no transition fires then, and
	 * without the stamp every request until the next relog would go out without X-RSN, so
	 * the site could never capture the account.
	 */
	int identityStampRetries;
	// Set on LOGGED_IN; the first tick with a name and account hash (or the cap) runs the stamp.
	boolean identityStampPending;
	int identityWaitTicks;

	void maybeStampIdentityOnTick() {
		if (!identityStampPending) return;
		// Past the cap, stamp anyway: stampIdentityAndGreet has its own retry for whatever is missing.
		if (!identityReady(getLocalPlayerName(), client.getAccountHash())
				&& ++identityWaitTicks < 5 /* MAX_IDENTITY_WAIT_TICKS */) return;
		identityStampPending = false;
		submit(this::stampIdentityAndGreet);
	}


	/** Both values are needed for the first-play claim: an RSN finds the synced row and the stable
	 * account hash is the continuity anchor that lets the site merge it without a manual step. */
	static boolean identityReady(String rsn, long accountHash) {
		return !placeholderName(rsn) && accountHash != -1L;
	}

	/**
	 * For a tick or two after LOGGED_IN the client names the local player "#Player1281". A real RSN
	 * never has a '#'; saying hello with the placeholder created statless "#PlayerNNN" join requests.
	 */
	static boolean placeholderName(String rsn) {
		return rsn == null || rsn.isEmpty() || rsn.indexOf('#') >= 0;
	}

	/**
	 * Send nothing for this character? Yes if it's marked Not my account — and, when the install has
	 * marked anything at all, also when the character can't be identified yet (fail closed).
	 */
	static boolean shouldPauseAccount(AccountOptOut optedOut, String rsn, long accountHash) {
		if (optedOut.isEmpty()) return false;
		return optedOut.contains(accountHash, rsn) || !identityReady(rsn, accountHash);
	}

	/** The stamped name is set and the live one differs from it — an in-game rename mid-session. */
	static boolean renamedMidSession(String stamped, String live) {
		return !Rsn.normalize(stamped).isEmpty() && !Rsn.normalize(live).isEmpty() && !Rsn.same(stamped, live);
	}

	/**
	 * Re-stamp identity when the logged-in name no longer matches what requests carry. Re-running
	 * the login round-trips (config, hello) is what lets the site's hash-matched rename path see the
	 * new name. The stamp is updated here first, on the client thread, so the next check doesn't fire
	 * a second re-greet while this one is still in flight.
	 */
	void restampIfRenamed() {
		var live = getLocalPlayerName();
		if (!renamedMidSession(apiClient.getCurrentRsn(), live) || !execLive()) return;
		log.info("Active character renamed");
		apiClient.setCurrentRsn(live);
		submit(this::stampIdentityAndGreet);
	}

	void stampIdentityAndGreet() {
		var rsn = getLocalPlayerName();
		var accountHash = client.getAccountHash();
		// Right after the LOGGED_IN transition the local player name (and account hash) can still be
		// unpopulated. Firing the first resolve with no X-RSN leaves the server unable to scope the
		// token to a clan_member; firing it with no account hash turns a safe first-use merge into a
		// manual verification suggestion. Retry either incomplete value a few times so the ordinary
		// path really does resolve and merge on login.
		if (!identityReady(rsn, accountHash)
				&& loggedIn()
				&& execLive()
				&& identityStampRetries < 5 /* MAX_IDENTITY_STAMP_RETRIES */) {
			identityStampRetries++;
			later(this::stampIdentityAndGreet, 2000);
			return;
		}
		identityStampRetries = 0;
		apiClient.setCurrentRsn(rsn);
		apiClient.setAccountHash(accountHash);
		tileTracker.forAccount(accountHash);
		// "Not my account" on this install: send nothing at all while this character is logged in —
		// no config, no hello, no drops. Set before anything below can fire a request. If the
		// retries ran out without a name or hash we can't tell whose character this is, so with
		// anything opted out it stays closed (shouldPauseAccount).
		var paused = shouldPauseAccount(optedOutAccounts, rsn, accountHash);
		apiClient.setAccountPaused(paused);
		if (paused) {
			automaticEvidence.clear();
			if (identityReady(rsn, accountHash) && optedOutAccounts.contains(accountHash, rsn))
				pendingSubmissionStore.discardCharacter(DiskFiles.fingerprint(apiClient.playerToken), rsn);
			log.info("Character tracking paused by local account preference");
			clearPausedAccountState();
			repaintSidebar();
			return;
		}
		// The name is known now; say so before the config round trip rather than after it.
		repaintSidebar();
		// Load Soulrend evidence rules immediately after identity and pause gates are resolved.
		// The legacy config refresh is not required by the native evidence API.
		safely("initial bingo evidence sync", automaticEvidence::sync);
		if (BingoApiClient.productionMode()) syncPush();
		// Pinned tiles fetched before the name was known came back with no team marked as yours, so
		// they showed a bare title until the 30s poll. Re-read them now that the site knows who's asking.
		safely("tileTracker", tileTracker::poll);
		// The board and event are what the member is waiting for; show them as soon as identity is resolved.
		repaintSidebar();
		identityStamped = true;
		repaintSidebar();
		checkSetup();
		repaintSidebar();
	}


	/** Forget the previous character's event state so nothing of it lingers while this one is paused. */
	void clearPausedAccountState() {
        if (pushSocket != null) pushSocket.scope(null);
        bingoCompletions.clear();
		pendingPet = null;
	}


	// -- The sidebar's account row ---------------------------------------------------------------

	/** What the side panel says about the logged-in character, or null when there's nothing to say. */
	AccountRow accountRow() {
		var rsn = apiClient.getCurrentRsn();
		if (rsn == null || !apiClient.isSignedIn()) return null;
		return new AccountRow(rsn, apiClient.isAccountPaused() ? AccountRow.State.PAUSED : AccountRow.State.TRACKING);
	}

	/**
	 * Run one of the account row's buttons off the EDT and report a one-line outcome to {@code done}
	 * (called on the executor — the panel marshals it).
	 */
	void accountAction(AccountRow.Action action, Consumer<String> done) {
		if (accountActionRunning || !execLive()) return;
		accountActionRunning = true;
		submit(() -> {
			try {
				done.accept(runAccountAction(action));
			} catch (RuntimeException e) {
				log.warn("Account action {} failed ({})", action, e.getClass().getSimpleName());
				done.accept("Something went wrong — try again.");
			} finally {
				accountActionRunning = false;
				repaintSidebar();
			}
		});
	}

	String runAccountAction(AccountRow.Action action) {
		var rsn = apiClient.getCurrentRsn();
		var hash = client.getAccountHash();
		if (!identityReady(rsn, hash) || !Rsn.same(rsn, getLocalPlayerName()))
			return "Log in to the account first.";
		switch (action) {
			case NOT_MINE:
				apiClient.setAccountPaused(true);
				automaticEvidence.clear();
				npcKillEvidenceSignals.clear();
				npcItemEvidenceSignals.clear();
				sessionGains.reset();
				optedOutAccounts = optedOutAccounts.with(hash, rsn);
				cfgSet(CFG_OPTED_OUT_ACCOUNTS, optedOutAccounts.serialize());
				pendingSubmissionStore.discardCharacter(DiskFiles.fingerprint(apiClient.playerToken), rsn);
				clearPausedAccountState();
				return "Tracking paused here. Manage account links on the website.";
			case TRACK_AGAIN:
				optedOutAccounts = optedOutAccounts.without(hash, rsn);
				cfgSet(CFG_OPTED_OUT_ACCOUNTS, optedOutAccounts.serialize());
				apiClient.setAccountPaused(false);
				stampIdentityAndGreet();
				return "Tracking resumed here, subject to event eligibility.";
			case DISPUTE:
				return "Manage character ownership on the Soulrend website or contact staff.";
			default:
				return "";
		}
	}

	// One-shot per login: say something about the plugin's own setup when there is something to say.
	// Not signed in is a fresh install, which used to get silence and now gets pointed at the way in;
	// signed in = connected, nothing to say. See SetupNudge for the rule
	// and the copy, and for why the fresh-install line is capped instead of repeating forever.
	boolean setupWarned;

	void checkSetup() {
		if (setupWarned) return;
		int shown = firstRunNudgesShown();
		var kind = SetupNudge.decide(config.playerToken(), shown);
		if (kind == SetupNudge.Kind.NONE) return;
		setupWarned = true;
		for (var line : SetupNudge.lines(kind)) sendChatMessage(line);
		// Counted on the install, not in memory: the point of the cap is that it survives the
		// restarts, and an in-memory count would re-arm every time RuneLite opened — which is
		// the nag the cap exists to prevent.
		if (kind == SetupNudge.Kind.FIRST_RUN) cfgSet(CFG_FIRST_RUN_NUDGES, String.valueOf(shown + 1));
	}

	/** How many first-run nudges this install has already printed. Absent/garbage reads as none. */
	int firstRunNudgesShown() {
		return (int) Math.max(0, cfgLong(CFG_FIRST_RUN_NUDGES));
	}



	/** Canonical server loot, with per-NPC client fallback correlation. */
	@Subscribe
	void onServerNpcLoot(ServerNpcLoot event) {
		if (event.getComposition() == null || pickpocketTick == client.getTickCount()) return;
		int npc = event.getComposition().getId();
		int tick = client.getTickCount();
		if (npcItemEvidenceSignals.server(npc, tick)) {
			automaticEvidence.observeDuplicateSource(event.getComposition().getName());
			automaticEvidence.drop(event.getItems(), "npc");
			tellNeeded(event.getItems());
		}
		if (npcKillEvidenceSignals.server(npc, tick)) automaticEvidence.npcKill(npc);
	}

	@Subscribe
	void onNpcLootReceived(NpcLootReceived event) {
		automaticEvidence.observeDuplicateSource(event.getNpc().getName());
		npcKillEvidenceSignals.client(event.getNpc().getId(), client.getTickCount(),
			automaticEvidence.deferredNpcKill(event.getNpc().getId()));
		var evidence = automaticEvidence.deferredNpcDrop(event.getItems());
		npcItemEvidenceSignals.client(event.getNpc().getId(), client.getTickCount(), () -> {
			if (evidence != null) evidence.run();
			tellNeeded(event.getItems());
		});
	}

	private void tellNeeded(Collection<ItemStack> loot) {
		if (neededItems != null) neededItems.looted(loot);
	}

	@Subscribe
	void onLootReceived(LootReceived event) {
		// Minigame loot isn't real — an LMS kill "drops" the victim's throwaway loadout — so never
		// post it to the drops channel or feed it to any bingo tile (drop/value/rare-drop).
		if (isExcludedPlayerLoot(event.getType(), event.getName())) return;
		// Classify supported loot without exposing player names or loot-key contents.
		var kind = "event";
		switch (event.getType()) {
			case NPC: kind = "npc"; break;
			case PICKPOCKET: kind = "pickpocket";
		}
		// Clue caskets arrive under RuneLite's casket/trail name, which varies by version
		// ("Reward Casket (Master)" / "Master Treasure Trail" / "Clue Scroll (Master)"); fold them all
		// to the "Clue Scroll (Tier)" the source picker offers so a clue-restricted drop tile matches.
		var source = normalizeClueSource(event.getName());
		// Loot RuneLite builds from an INVENTORY DIFF (rubbing a tarnished Maggot King drop clean)
		// also picks up a gear swap made in the same moment: an unequipped Inquisitor's hauberk
		// landing in the inventory was reported as "loot from Tarnished longsword", credited an
		// "any Nightmare unique" tile and posted a 94m rare drop. Nothing worn a tick ago is loot.
		// Same for a searched bird nest: a Lightbearer taken off as the nest opened posted as a 3m drop.
		List<ItemStack> items = new ArrayList<>(event.getItems());
		if (isInventoryDiffLoot(source, event.getType())) {
			var worn = new HashSet<>(lastWornItemIds);
			worn.addAll(wornItemIds());
			items = withoutWorn(items, worn);
			if (items.isEmpty()) return;
		}
		// Generic NPC loot duplicates the canonical server/fallback signal.
		if (!"npc".equals(kind) && !isInventoryDiffLoot(source, event.getType())) {
			if ("event".equals(kind) && !isLootKeyEvent(source)) automaticEvidence.observeDuplicateEvent(source);
			automaticEvidence.drop(items, kind);
		}
	}

	/** Loot sources RuneLite reads off an inventory diff, which a same-tick gear swap pollutes. */
	static boolean isInventoryDiffLoot(String source, LootRecordType type) {
		if (source == null || type == LootRecordType.NPC || type == LootRecordType.PLAYER) return false;
		var s = source.toLowerCase(ROOT);
		// RuneLite TFA_CHESTS emits a dedicated reward-container event, not an inventory diff.
		if (type == LootRecordType.EVENT && s.equals("fractured archive")) return false;
		// "Tarnished chest" is a chest, not the rub-clean diff.
		if (s.startsWith("tarnished ")) return !s.equals("tarnished chest");
		// Nests, sacks, crates, chests and pickpockets are all read off the inventory. Only reward
		// windows aren't, and there a worn copy of the reward is a real second drop.
		for (var w : REWARD_WINDOWS) if (s.contains(w)) return false;
		return true;
	}

	static final String[] REWARD_WINDOWS = {"chambers of xeric", "theatre of blood", "tombs of amascut",
		"barrows", "clue scroll", "fortis colosseum", "lunar chest", "gauntlet"};

	/** {@code items} minus anything the player was wearing (an unequip, not a reward). */
	static List<ItemStack> withoutWorn(Collection<ItemStack> items, Set<Integer> wornIds) {
		var out = new ArrayList<>(items);
		out.removeIf(it -> wornIds.contains(it.getId()));
		return out;
	}

	static final String[] CLUE_TIERS = {"beginner", "easy", "medium", "hard", "elite", "master"};

	/** Normalise any clue-casket loot source to "Clue Scroll (Tier)" (the source-picker form); returns
	 *  {@code name} unchanged when it isn't a tiered clue reward (e.g. a Tempoross casket, which has no
	 *  clue tier). */
	static String normalizeClueSource(String name) {
		if (name == null) return null;
		var lower = name.toLowerCase(ROOT);
		if (!lower.contains("clue") && !lower.contains("treasure trail") && !lower.contains("casket")) return name;
		for (var tier : CLUE_TIERS) {
			if (lower.contains(tier)) return "Clue Scroll (" + Character.toUpperCase(tier.charAt(0)) + tier.substring(1) + ")";
		}
		return name;
	}

	/** Player kills and opened PK loot keys are never eligible loot observations. */
	static boolean isExcludedPlayerLoot(LootRecordType type, String source) {
		return type == LootRecordType.PLAYER || isLootKeyEvent(source);
	}





	@Subscribe
	void onChatMessage(ChatMessage event) {
		// Our own lines name kills, drops and tiles: never read them as something the game said.
		if (event.getType() == GAMEMESSAGE && event.getMessage() != null
			&& stripChatTags(event.getMessage()).startsWith("[Soulrend] ")) return;
		var ltb = budgetPilot;
		if (ltb != null && (event.getType() == GAMEMESSAGE || event.getType() == ChatMessageType.SPAM
			|| event.getType() == ChatMessageType.FRIENDSCHATNOTIFICATION) && event.getMessage() != null) { // Raids use the last one.
			ltb.gameMessage(net.runelite.client.util.Text.removeTags(event.getMessage()), client.getTickCount(), client.getGameCycle());
		}
		var msg = event.getMessage();
		if (msg == null || msg.isEmpty()) return;
		var ct = event.getType();
		var plain = stripChatTags(msg);
		if (ct == GAMEMESSAGE) {
            automaticEvidence.activityMessage(plain);
            if (BingoApiClient.productionMode() && !statsUnsettled && loggedIn()
                && !statsAreArtificial() && apiClient != null && !apiClient.isAccountPaused()) {
                sessionGains.activity(getLocalPlayerName(), apiClient.playerToken, ActivityObjectiveSignals.parse(plain));
            }
        }
		if (ct == GAMEMESSAGE || ct == FRIENDSCHATNOTIFICATION)
			automaticEvidence.combatLine(plain, ct == FRIENDSCHATNOTIFICATION, client.getTickCount());

		if (!PLAYER_AUTHORED_CHAT.contains(ct)) {
			var stripped = MARKUP_TAG.matcher(msg).replaceAll("");
			if (ChatPatterns.full("pickpocket", stripped) != null) pickpocketTick = client.getTickCount();

			// Only explicit server-generated acquisition lines for the local character.
			var petBroadcast = CLAN_PET_BROADCAST_PATTERN.matcher(plain);
			if (petBroadcast.matches() && Rsn.same(petBroadcast.group(1), getLocalPlayerName()))
				claimPetName(petBroadcast.group(2).trim());
		}

		// FRIENDSCHATNOTIFICATION carries the ToA/ToB raid completion-TIME summary lines
		// ("… total completion time: mm:ss") — a legacy channel, NOT GAMEMESSAGE — so it must
		// be accepted or timed raid clears never see the real raid time and mis-correlate a
		// per-room duration instead. This mirrors RuneLite's own ChatCommandsPlugin, which
		// allows the same type for exactly this reason.
		if (!PARSED_CHAT.contains(ct)) return;
		// Absolute boss count observations are local session statistics; WOM is authoritative.
		var killCount = KillCountLine.find(plain);
		if (killCount != null && killCount.count > 0) observeBossCount(killCount.name, killCount.count);
		var delveMatcher = find("kc.deep_delves", plain);
		if (delveMatcher != null) {
			try {
				int kc = Integer.parseInt(delveMatcher.group("count").replace(",", ""));
				observeBossCount(DOOM_BOSS_NAME, kc);
			} catch (NumberFormatException ignored) {
			}
		}
		// Combat achievement task completion. Credits CA bingo tiles first (independent of the
		// notification toggle), then — when announcements are on — stashes the parse to finish
		// on the next game tick (the points varbit hasn't settled yet; it's read there to detect
		// a tier clear). With the in-game "Repeat completion" setting on, already-owned tasks
		// re-fire this exact line (plus a " (N points)" suffix), which is what lets CA tiles
		// count tasks the player completed before the event.
		var caMatcher = find("ca.task", plain);
		if (caMatcher != null) {
			var caTier = CombatAchievementTier.byName(caMatcher.group("tier"));
			if (caTier != null) {
				var caTask = CA_TASK_POINTS.matcher(caMatcher.group("task").trim()).replaceAll("").trim();
				pendingCaTasks.add(new PendingCaTask(caTier, caTask));
			}
		}
		// Passive local pet acquisition observation. No source guessing, upload, or automatic credit.
		var duplicatePet = find("pet.duplicate", msg) != null;
		if (duplicatePet || find("pet.drop", msg) != null) handlePetDrop(duplicatePet);
        if (ct == GAMEMESSAGE) {
            if (duplicatePet) automaticEvidence.saveDuplicateSignal(true);
            else if ("You have a funny feeling that you would have received a Champion's scroll.".equals(plain))
                automaticEvidence.saveDuplicateSignal(false);
        }
	}



	void boardChanged() {
		var panel = sidebarPanel;
		if (panel != null) panel.boardChanged();
	}

	/* ----------------------------- Item-gain tiles ----------------------------- */
	/**
	 * Counts tracked items appearing in the inventory (fishing catches, cooked food, jarred
	 * implings) toward gain tiles. Diffs each inventory snapshot against the previous one;
	 * gains while a bank/GE/deposit/trade/seed-vault interface is open (or just closed), or
	 * right after a ground "Take", are recorded but never credited — those are moves, not
	 * gathers. Unequipping tracked wearables still reads as a gain; the baked running total
	 * on the proof screenshot is the audit trail for that (same trust model as kill tiles).
	 */
	@Subscribe
	void onItemContainerChanged(ItemContainerChanged event) {
		// Opening the bank ends a Lower the Better attempt: supplies could change unseen.
		var ltb = budgetPilot;
		if (ltb != null && event.getContainerId() == InventoryID.BANK) ltb.bankOpened();
		// Flag inventory OR worn changes; the actual diff runs once on the next onGameTick, after
		// both containers have settled. Equipping/unequipping touches both in the same tick, so
		// diffing here per-container would read the unequip's inventory bump as a phantom gain.
		int id = event.getContainerId();
		if (id == InventoryID.INV || id == InventoryID.WORN) heldItemsDirty = true;
	}


	/**
	 * Coalesced gain diff over held items (inventory + worn equipment). Runs at most once per
	 * game tick from {@link #onGameTick}. Counting the two containers together means an equip or
	 * unequip — a move between them — cancels out, so only genuinely acquired items credit a gain
	 * tile. Ground-pickup / telegrab / trade-close / bank guards still suppress non-gather flows.
	 */
	void updateHeldItemGains() {
		var counts = new HashMap<Integer, Integer>();
		addContainerCounts(counts, InventoryID.INV);
		addContainerCounts(counts, InventoryID.WORN);
		var previous = lastHeldItemCounts;
		lastHeldItemCounts = counts;

		// Baseline snapshot (login/config load), no live gain tiles, a blackout, bank/GE/trade/seed vault
		// open, a recent ground Take or telegrab, an interface just closed, or emptied from storage:
		// record only.
		int tick = client.getTickCount();
		if (previous == null || gainSuppressingInterfaceOpen()
				|| tick - lastGroundTakeTick <= 2 || tick - lastTelegrabTick <= 8 /* TELEGRAB_GUARD_TICKS */
				|| tick - lastSuppressCloseTick <= 2 || tick - lastStorageMoveTick <= 2) return;

		if (automaticEvidence.hasGatheringRules()) {
			automaticEvidence.gathering(previous, counts, tick);
		}
	}

	Set<Integer> wornItemIds() {
		var c = client.getItemContainer(InventoryID.WORN);
		if (c == null) return emptySet();
		var ids = new HashSet<Integer>();
		for (var item : c.getItems()) if (item != null && item.getId() > 0) ids.add(item.getId());
		return ids;
	}


	void addContainerCounts(Map<Integer, Integer> counts, int containerId) {
		var c = client.getItemContainer(containerId);
		if (c == null) return;
		for (var item : c.getItems()) if (item != null && item.getId() > 0) counts.merge(item.getId(), Math.max(1, item.getQuantity()), Integer::sum);
	}

	/**
	 * Ground-pickup guards: a "Take" (or a Telekinetic Grab cast) makes a later inventory
	 * change look like a fresh gain when it's really floor loot.
	 */
	@Subscribe
	void onMenuOptionClicked(MenuOptionClicked event) {
		var opt = event.getMenuOption();
		var target = event.getMenuTarget();
		var pilot = budgetPilot;
		if (pilot != null) pilot.filmClick(client, event.getMenuAction());
		proofKillcams.clicked(client, event.getMenuAction());
		// The bag beside an open bank is another widget, and drinking works there too.
		if (pilot != null) {
			pilot.itemClicked(opt, event.isItemOp() || event.getWidget() == null ? event.getItemId() : event.getWidget().getItemId());
			pilot.clicked(event.getMenuAction(), opt, TeleportWatch.clickedTile(client, event.getParam0(), event.getParam1()));
		}
		if ("Take".equalsIgnoreCase(opt)) lastGroundTakeTick = client.getTickCount();
		else if (isStorageMove(opt)) lastStorageMoveTick = client.getTickCount();
		else if ("Cast".equalsIgnoreCase(opt) && target != null && target.contains("Telekinetic Grab")) lastTelegrabTick = client.getTickCount();
	}

	/**
	 * Options that take items OUT of a storage item into the inventory: "Empty" (fish barrel, log
	 * basket, coal/gem bag, herb sack, seed box, plank sack…), "Withdraw…" and "Remove…" from an
	 * item's own interface. A move, never a gather.
	 */
	static boolean isStorageMove(String option) {
		if (option == null) return false;
		var o = option.trim().toLowerCase(ROOT);
		return o.startsWith("empty") || o.startsWith("withdraw") || o.startsWith("remove");
	}

	/** True while an interface whose item flows aren't "gathering" is open. */
	boolean gainSuppressingInterfaceOpen() {
		for (int id : MOVE_INTERFACES) if (client.getWidget(id, 0) != null) return true;
		// Bought isn't gathered: a shop would otherwise sell a "catch 100 karambwan" tile.
		return client.getWidget(InterfaceID.SHOPMAIN, 0) != null;
	}


    /** Resolve the current consent at execution time, not a potentially stale config event. */
    private void pruneCurrentEvidence(String session) {
        pruneCurrentEvidence(session, false);
    }

    /** Periodic maintenance also expires files when no current session is available. */
    void pruneCurrentEvidence(String session, boolean expireQueue) {
        String token = config.playerToken();
        if (!Objects.equals(session, DiskFiles.fingerprint(token)) || session == null || session.isEmpty()) {
            if (expireQueue) pendingSubmissionStore.loadAll();
            return;
        }
        String marker = cfgGet(EvidenceConsent.KEY);
        String retained = config.automaticEvidence() && EvidenceConsent.reviewed(token, marker) ? marker : null;
        if (expireQueue) {
            pendingSubmissionStore.loadAndDiscardUnauthorized(session, retained);
        } else {
            pendingSubmissionStore.discardUnauthorized(session, retained);
        }
    }

	/** Native evidence synchronization and retry, with authenticated live invalidations. */
	void retryPendingSubmissions() {
        // Expire and consent-prune in one scan before any network call.
        pruneCurrentEvidence(DiskFiles.fingerprint(config.playerToken()), true);
		syncPush();
		automaticEvidence.sync();
	}

	/** Drop the credential-scoped sidebar view immediately; native HTTP refresh is authoritative. */
	synchronized void refreshNowAndRepaint() {
		if (sidebarPanel != null) invokeLater(sidebarPanel::clearForCredentialChange);
		if (!execLive()) return;
		if (!apiClient.isConfigured()) {
			identityStamped = false;
			repaintSidebar();
			return;
		}
		submit(this::repaintSidebar);
	}


	/* -------------------------------------------------------------- */
 /* Player/account helpers                                          */
 /* -------------------------------------------------------------- */
	String getLocalPlayerName() {
		var p = client == null ? null : client.getLocalPlayer();
		return p == null ? null : p.getName();
	}



	/**
	 * Whether a character is logged in. A pinned tile is a widget over the GAME, so there is nothing to
	 * pin it to at the login screen — and pinning there would file it under whatever board the last
	 * account was on, not the one about to log in.
	 */
	boolean inGame() {
		return client != null && loggedIn();
	}

	/** Only an authenticated, non-paused in-game character can pin a native objective. */
	boolean supportsTileTracker() {
		return apiClient != null && apiClient.isConfigured() && !apiClient.isAccountPaused() && inGame();
	}

	TileTracker tileTracker() {
		return tileTracker;
	}

	/** Pin or unpin a tile's in-game widget, fetching a fresh pin straight away. */
	void setTrackedTile(int eventId, int tileId, boolean on) {
		if (eventId <= 0 || tileId <= 0 || !supportsTileTracker()) return;
		tileTracker.set(eventId, tileId, on);
		submit(() -> safely("tileTracker", () -> tileTracker.refresh(tileId)));
	}


	/** Bring settings saved by earlier versions in line, before the API client reads them. */
	void migrateSettings() {
		// The chat hiding option is gone; the chatbox is always visible in proofs.
		for (String key : List.of("hideEvidenceSocialChat", "socialChatHiddenByDefault")) {
			if (cfgGet(key) != null) configManager.unsetConfiguration(SoulrendBuild.CONFIG_GROUP, key);
		}
		// The site picker is gone. A token issued by staging must not be sent to production.
		String server = SoulrendBuild.STAGING_ONLY ? null : cfgGet("server");
		if (server != null) {
			if ("STAGING".equals(server)) {
				configManager.unsetConfiguration(SoulrendBuild.CONFIG_GROUP, "playerToken");
			}
			configManager.unsetConfiguration(SoulrendBuild.CONFIG_GROUP, "server");
		}
		// Screenshots used to be off until a popup was answered, and signing out switched them off again.
		// Whoever answered "Disable screenshots" on this connection stays off; every other saved "off" was no choice.
		if (cfgGet("screenshotsOnByDefault") == null) {
			boolean answered = Stream.of(EvidenceConsent.KEY, "evidenceConsentV2", "evidenceConsentV1")
				.anyMatch(answer -> EvidenceConsent.reviewed(cfgGet("playerToken"), cfgGet(answer)));
			if (!answered && "false".equals(cfgGet("automaticEvidence")))
				cfgSet("automaticEvidence", "true");
			cfgSet("screenshotsOnByDefault", "true");
		}
		// Test builds had these off and RuneLite saved that. No released build did, so there "off" was chosen.
		if (SoulrendBuild.STAGING_ONLY) {
			for (String key : List.of("killcamMouse", "proofKillcams")) {
				if (cfgGet(key + "OnByDefault") != null) continue;
				if ("false".equals(cfgGet(key))) cfgSet(key, "true");
				cfgSet(key + "OnByDefault", "true");
			}
		}
		// The board used to be on by default and RuneLite saved that, so a saved "on" was no choice.
		if (cfgGet("boardOffByDefault") == null) {
			if ("true".equals(cfgGet("boardOnScreen"))) cfgSet("boardOnScreen", "false");
			cfgSet("boardOffByDefault", "true");
		}
		mergeSettings();
		bindEvidenceToSession();
	}

	/**
	 * Settings that became one. A part that was switched off stays off wherever the new choice allows it.
	 * RuneLite has stored the new defaults by now, so an old key that is still there says that this has to run.
	 */
	private void mergeSettings() {
		if (saved("attemptKillcams", "proofKillcams")) cfgSet("killcams", "" + (on("attemptKillcams") && on("proofKillcams")));
		if (saved("saveUncertainEvidence", "submitInferredDuplicates"))
			cfgSet("unclearDrops", ("true".equals(cfgGet("submitInferredDuplicates")) ? UnclearDrops.SEND
				: "true".equals(cfgGet("saveUncertainEvidence")) ? UnclearDrops.KEEP : UnclearDrops.IGNORE).name());
		if (saved("selfTileBanner", "teamCompletionBanner"))
			cfgSet("tilePopups", TilePopups.of(on("selfTileBanner"), on("teamCompletionBanner")).name());
		if (saved("fireworks", "bingoPopupAnimations"))
			cfgSet("popupEffects", (!on("bingoPopupAnimations") ? PopupEffects.NONE
				: on("fireworks") ? PopupEffects.FIREWORKS : PopupEffects.NO_FIREWORKS).name());
		if (!on("showCheers")) cfgSet("welcomeBack", "false");
		if (!on("killReceipt")) cfgSet("attemptCostOverlay", "false");
		var big = List.of("bingoCompletionSound", "teamBingoCompleteSound", "bonusUnlockSound",
			"bingoStartEndSound", "lowerTheBetterSounds", "huntSounds");
		var small = List.of("ownProgressSound", "teammateProgressSound", "extraSounds");
		if (cfgGet("bannerSound") != null)
			cfgSet("sounds", (!on("bannerSound") || big.stream().noneMatch(this::on) ? SoundLevel.OFF
				: small.stream().allMatch(this::on) ? SoundLevel.EVERYTHING : SoundLevel.BIG_MOMENTS).name());
		if ("true".equals(cfgGet("companionReducedMotion")))
			cfgSet("companionMotion", com.soulrend.overhaul.visual.VisualMotion.Profile.PERFORMANCE.name());
		var gone = new ArrayList<>(List.of("attemptKillcams", "proofKillcams", "saveUncertainEvidence", "submitInferredDuplicates",
			"selfTileBanner", "teamCompletionBanner", "bingoUnlockPopups", "fireworks", "bingoPopupAnimations", "showCheers",
			"killReceipt", "bannerSound", "companionReducedMotion", "quietFights", "lineCompleteSound", "evidenceCaptureBanner"));
		gone.addAll(big);
		gone.addAll(small);
		for (String key : gone) if (cfgGet(key) != null) configManager.unsetConfiguration(SoulrendBuild.CONFIG_GROUP, key);
	}

	private boolean saved(String... keys) { return Stream.of(keys).anyMatch(key -> cfgGet(key) != null); }

	/** For old switches that were on by default. */
	private boolean on(String key) { return !"false".equals(cfgGet(key)); }

	/** Screenshots queued from here on belong to this connection. Nothing is asked: the setting decides. */
	private void bindEvidenceToSession() {
		String token = cfgGet("playerToken");
		if (token == null || token.isBlank() || EvidenceConsent.reviewed(token, cfgGet(EvidenceConsent.KEY))) return;
		cfgSet(EvidenceConsent.KEY, EvidenceConsent.freshMarker(token));
	}

	/** One connection for every RuneLite profile on this computer: save this profile's, or take the saved one. */
	void shareConnection() {
		String token = savedConnection.sync(cfgGet("playerToken"));
		String current = cfgGet("playerToken");
		if (token != null && (current == null || current.isBlank())) cfgSet("playerToken", token);
	}

	void configureApiClient() {
		apiClient.configure(config.playerToken());
	}




	static boolean empty(String s) {
		return s == null || s.isEmpty();
	}

	static boolean empty(Collection<?> c) {
		return c == null || c.isEmpty();
	}





	/** Ask the sidebar to re-read, from the EDT — it is Swing, and callers here are on worker threads. */
	void repaintSidebar() {
		var panel = sidebarPanel;
		if (panel != null) invokeLater(panel::refresh);
	}




	boolean opaqueChatbox() {
		return !client.isResized() || client.getVarbitValue(VarbitID.CHATBOX_TRANSPARENCY) == 0;
	}


	/**
	 * Live push on, off, or re-ticketed: it listens for the board (and team) this config answers for,
	 * so a new one of either needs a new ticket. Off where the site doesn't run it.
	 */

	void syncPush() {
		var p = pushSocket;
        if (BingoApiClient.productionMode()) {
            String character = apiClient.getCurrentRsn(), token = apiClient.playerToken;
            if (p != null) p.scope(loggedIn() && !statsAreArtificial() && !apiClient.isAccountPaused()
                && token != null && !token.isBlank() && character != null && !character.isBlank()
                ? PushSocket.soulrendScope(token, character) : null);
            return;
        }
		if (p != null) p.scope(null);
	}

	/** A view from the live push (docs/PLUGIN_WIRE.md), applied off the socket's thread. */
    // Coalesce native invalidations. The normal HTTP reads revalidate identity.
    private final java.util.concurrent.atomic.AtomicBoolean liveRefreshQueued = new java.util.concurrent.atomic.AtomicBoolean();

    /** Sidebar reads use their existing interactive HTTP executor, not the
     * evidence scheduler. The panel rechecks scope at both dispatch and paint. */
    void requestSidebarProgressRefresh(String token, String character) {
        var panel = sidebarPanel;
        var ex = executor;
        if (panel == null || ex == null || ex.isShutdown()) return;
        invokeLater(() -> {
            if (executor == ex && !ex.isShutdown() && sidebarPanel == panel)
                panel.queueScopedBingoRefresh(token, character);
        });
    }

	private void showReceipt(BudgetPilotController.KillResult kill) {
		if (!kill.improves()) return; // The same or a higher cost is no news: it is in the sidebar.
		Runnable news = () -> announce(killSound(kill), KillReceipt.chat(kill));
		if (!config.attemptCostOverlay()) {
			news.run();
			return;
		}
		clogBanner.bingoCards.offer(KillReceipt.card(now(), kill, news));
	}

	/** Only the best news of a kill is heard. The first kill is a personal best. */
	static BannerSoundService.BingoCue killSound(BudgetPilotController.KillResult kill) {
		return kill.leader >= 0 && kill.gp < kill.leader ? BannerSoundService.BingoCue.EVENT_RECORD : BannerSoundService.BingoCue.PERSONAL_BEST;
	}

	/** An event of this character just opened: whatever shows events looks again now. Worker thread. */
	void eventStarted(String token, String character) {
		requestSidebarProgressRefresh(token, character);
		var pilot = budgetPilot;
		if (pilot != null) pilot.lookSoon();
		lookAtHuntSoon();
	}

	private void lookAtHuntSoon() {
		var current = hunts;
		if (current != null) current.lookSoon();
	}

	void onPush(JsonObject m) {
        if (BingoApiClient.productionMode()) {
            if (!execLive()) return;
            String token = apiClient.playerToken, character = apiClient.getCurrentRsn();
            requestSidebarProgressRefresh(token, character);
            lookAtHuntSoon();
            if (!liveRefreshQueued.compareAndSet(false, true)) return;
            var ex = executor;
            if (ex == null) {
                liveRefreshQueued.set(false);
                return;
            }
            try {
                ex.schedule(() -> {
                    liveRefreshQueued.set(false);
                    safely("live bingo refresh", () -> {
                        if (executor != ex || !Objects.equals(token, apiClient.playerToken)
                            || !Rsn.same(character, apiClient.getCurrentRsn())
                            || !loggedIn() || apiClient.needsSignIn() || apiClient.isAccountPaused()
                            || statsAreArtificial()) return;
                        automaticEvidence.sync();
                        if (tileTracker != null) tileTracker.poll();
                    });
                }, 250, TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.RejectedExecutionException e) {
                liveRefreshQueued.set(false);
            }
            return;
        }
	}




	/** {@code norm} of each name, skipping nulls and anything {@code norm} turns into null. */
	static Set<String> names(List<String> raw, Function<String, String> norm) {
		Set<String> out = new HashSet<>();
		if (raw != null) for (var r : raw) {
			var n = r == null ? null : norm.apply(r);
			if (n != null) out.add(n);
		}
		return out;
	}







	/**
	 * Normalize a boss name for matching: lowercase, non-alphanumeric → space, collapse. Mirrors the
	 * server's lib/pluginStats so a KC line's boss name lines up with the config's watch-list
	 * regardless of punctuation — e.g. "Tombs of Amascut: Expert Mode" ↔ "tombs of amascut expert mode".
	 */
	static String normalizeBossName(String s) {
		return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
	}

	/** Observe the character's own absolute boss count for local session gains. */
	void observeBossCount(String bossName, int kc) {
		if (!statsUnsettled && loggedIn() && !statsAreArtificial() && apiClient != null && !apiClient.isAccountPaused())
			sessionGains.boss(getLocalPlayerName(), apiClient.playerToken, bossName, kc);
	}





	/** A number this plugin stored in config; 0 when it's missing or corrupt. */
	long cfgLong(String key) {
		try {
			var v = cfgGet(key);
			return empty(v) ? 0 : Long.parseLong(v.trim());
		} catch (RuntimeException e) {
			return 0;
		}
	}







	static int sizeOf(Map<?, ?> map) {
		return map == null ? 0 : map.size();
	}

	static int sizeOf(List<?> list) {
		return list == null ? 0 : list.size();
	}




	/**
	 * Record {@code key} as seen at {@code now} — unless it was already seen within {@code windowMs},
	 * in which case this is the duplicate and nothing changes. True when this one counts.
	 */
	static <K> boolean claim(Map<K, Long> seen, K key, long now, long windowMs) {
		synchronized (seen) {
			var last = seen.get(key);
			if (last != null && now - last < windowMs) return false;
			seen.put(key, now);
			return true;
		}
	}



	/**
	 * True when this loot event is an opened loot key ("Loot Chest"), not a
	 * regular drop.
	 */
	static boolean isLootKeyEvent(String source) {
		if (source == null) return false;
		var s = source.toLowerCase();
		return s.equals("loot chest") || s.contains("loot key");
	}


	/**
	 * The raid modes the game appends to a base name. A CLOSED SET, deliberately.
	 *
	 * The first attempt at this accepted any extra words after the base, on the reasoning that "a
	 * mode always adds words". It does — but so does a longer unrelated name once punctuation is
	 * stripped for matching: "Kree'Arra" normalises to "kree arra", so the apostrophe manufactures
	 * exactly the word boundary the check was leaning on, and "Kree" would have matched it. There
	 * are four of these in the game and they never change without a raid release, so naming them is
	 * both safer and more honest than a shape test.
	 */
	static final Set<String> RAID_MODE_SUFFIXES = Set.of("challenge mode", "entry mode", "expert mode", "hard mode");

	/**
	 * Does a kill-count line for {@code kcName} describe a kill of {@code source}?
	 *
	 * True for the same activity, and for any MODE of it — "Tombs of Amascut" is credited by
	 * "Tombs of Amascut: Expert Mode", because RuneLite's loot event and the game's chat line are
	 * naming the same raid.
	 */
	static boolean kcLineBelongsTo(String source, String kcName) {
		if (source == null || kcName == null) return false;
		var want = normalizeBossName(source);
		var seen = normalizeBossName(kcName);
		if (want.isEmpty() || seen.isEmpty()) return false;
		if (seen.equals(want)) return true;
		return seen.startsWith(want + " ") && RAID_MODE_SUFFIXES.contains(seen.substring(want.length() + 1));
	}

	/** A short-lived passive observation, never submitted as evidence or used to infer loot source. */
	static final long PET_NAME_WINDOW_MS = 6_000;
	static final class PendingPet {
		final boolean duplicate;
		final String rsn;
		final long at;
		final int followerBefore;
		String name;

		PendingPet(boolean duplicate, String rsn, long at, int followerBefore) {
			this.duplicate = duplicate;
			this.rsn = rsn;
			this.at = at;
			this.followerBefore = followerBefore;
		}
	}
	volatile PendingPet pendingPet;

	void handlePetDrop(boolean duplicate) {
		if (!loggedIn() || apiClient == null || !apiClient.isConfigured() || apiClient.isAccountPaused()) return;
		String rsn = getLocalPlayerName();
		if (placeholderName(rsn)) return;
		var follower = client.getFollower();
		pendingPet = new PendingPet(duplicate, rsn, now(), follower == null ? -1 : follower.getIndex());
	}

	private PendingPet currentPet() {
		var pet = pendingPet;
		if (pet == null) return null;
		if (!loggedIn() || apiClient == null || !apiClient.isConfigured() || apiClient.isAccountPaused()
			|| !Rsn.same(pet.rsn, getLocalPlayerName()) || now() - pet.at > PET_NAME_WINDOW_MS) {
			pendingPet = null;
			return null;
		}
		return pet;
	}

	void claimPetName(String name) {
		var pet = currentPet();
		if (pet != null && pet.name == null && name != null && !name.isBlank()) pet.name = name;
	}

	void namePetFromSurroundings() {
		var pet = currentPet();
		if (pet == null || pet.name != null || pet.duplicate) return;
		var follower = client.getFollower();
		if (follower != null && follower.getIndex() != pet.followerBefore) claimPetName(follower.getName());
	}


	/**
	 * Handles a parsed combat-task completion (run a tick after the chat line
	 * so the CA points varbit has settled). Posts the individual task if it
	 * clears the configured min tier, and a separate tier-clear post when this
	 * task pushed total points across a tier threshold.
	 */
	void handleCombatAchievements(List<PendingCaTask> batch) {
		int total = client.getVarbitValue(VarbitID.CA_POINTS);
		// Points before this batch — only used to detect a tier-threshold crossing. With no baseline
		// yet, fall back to the current total so we never post a phantom tier clear.
		int before = caPointsInitialized ? lastCaPoints : total;

		automaticEvidence.combatBatch(batch, caPointsInitialized, before, total);


		lastCaPoints = total;
	}




	/**
	 * Parses the quest-completed scroll text into the quest name. Ported from
	 * RuneLite's ScreenshotPlugin (BSD-2) so all the scroll's text variants
	 * resolve correctly — RFD subquests become "Recipe for Disaster - X",
	 * "completely completed Rag and Bone Man" becomes "Rag and Bone Man II",
	 * and names genuinely containing "Quest" (Legends' Quest, Doric's Quest)
	 * keep the word. Returns null when nothing matches. Package-private for
	 * the unit test.
	 */
	static String parseQuestScroll(String text) {
		var m1 = QUEST_PATTERN_1.matcher(text);
		var m2 = QUEST_PATTERN_2.matcher(text);
		var m = m1.matches() ? m1 : m2;
		if (!m.matches()) return null;
		var quest = m.group("quest");
		var verb = m.group("verb") != null ? m.group("verb") : "";
		if (verb.contains("kind of")) quest += " partial completion";
		else if (verb.contains("completely")) quest += " II";
		var questAndVerb = quest + verb;
		if (RFD_TAGS.stream().anyMatch(questAndVerb::contains)) quest = "Recipe for Disaster - " + quest;
		var questName = quest;
		if (WORD_QUEST_IN_NAME_TAGS.stream().anyMatch(questName::contains)) quest += " Quest";
		return quest;
	}


	/**
	 * True when the current world's stats aren't the player's real main-game progression, so level-up
	 * and total-level milestones must be suppressed. PvP Arena hands out a preset max-stat account;
	 * Leagues (SEASONAL) / Deadman / hardcore / Tournament / Beta / Fresh Start / Quest Speedrunning / LMS / no-save
	 * worlds are separate saves or preset loadouts. Hopping onto one otherwise spams "level 99!" for
	 * stats the player never trained.
	 */
	boolean statsAreArtificial() {
		var w = client.getWorldType();
		return w != null && !disjoint(w, ARTIFICIAL_WORLDS);
	}

	static final Set<WorldType> ARTIFICIAL_WORLDS;
	static {
		// Every separate-save mode (WorldInfo) plus the preset-loadout minigame worlds.
		var w = EnumSet.copyOf(WorldInfo.SEPARATE_SAVE);
		w.addAll(WorldInfo.PRESET);
		ARTIFICIAL_WORLDS = unmodifiableSet(w);
	}






	private static final long SPLIT_CHAT_RESTORE_NANOS = TimeUnit.SECONDS.toNanos(1);
	private final SplitChatHider splitChatHider = new SplitChatHider();

	/** Capture the next rendered frame, with split private messages off the screen for just that frame. */
	void onEvidenceFrame(Consumer<BufferedImage> work) {
		clientThread.invoke(() -> {
			if (!execLive() || drawManager == null) return;
			var splitChat = splitChatHider.hide(client);
			// Every-frame listeners run before all next-frame ones, so another plugin's
			// screenshot of the same frame cannot restore the messages before this check.
			Runnable frameDrawn = splitChat::frameDrawn;
			drawManager.registerEveryFrameListener(frameDrawn);
			Runnable restore = () -> {
				drawManager.unregisterEveryFrameListener(frameDrawn);
				splitChat.release();
			};
			// RuneLite drops the frame listener if it cannot read the image. Bring the messages back anyway.
			long started = System.nanoTime();
			clientThread.invokeLater(() -> {
				if (!splitChat.released() && System.nanoTime() - started < SPLIT_CHAT_RESTORE_NANOS) return false;
				restore.run();
				return true;
			});
			drawManager.requestNextFrameListener(image -> {
				try {
					acceptEvidenceFrame(image, splitChat.absentFromFrame(), work);
				} finally {
					restore.run();
				}
			});
		});
	}

	private void acceptEvidenceFrame(Image image, boolean splitChatAbsent, Consumer<BufferedImage> work) {
		if (!execLive() || !(image instanceof BufferedImage) || !client.isClientThread()) return;
		if (client.getGameState() != GameState.LOGGED_IN) return;
		// Resolve widget bounds at draw completion, not when the request was queued.
		// Chat, scroll position and window size can change before the rendered frame.
		var pin = client.getWidget(InterfaceID.BankpinKeypad.UNIVERSE);
		if (pin != null && !pin.isHidden()) return;
		// Widget coordinates are in the unstretched render space; DrawManager's
		// image can be stretched and/or HiDPI. Use one logical size for both
		// clipping and the subsequent pixel transform.
		var size = client.getRealDimensions();
		if (size == null || size.width <= 0 || size.height <= 0) return;
		var masks = EvidenceChatPrivacy.masks(client, splitChatAbsent, size.width, size.height);
		if (masks == null) return;
		var redacted = EvidenceFramePrivacy.redact((BufferedImage) image, masks, size.width, size.height);
		if (redacted == null || !execLive()) return;
		try { executor.submit(() -> work.accept(redacted)); }
		catch (RejectedExecutionException ignored) { }
	}

	/** Wider than this (a big or HiDPI window), a proof is scaled down: the stamp and the detail read the same. */
	static final int PROOF_MAX_WIDTH = 1920;

	/** A proof frame as a JPEG (no alpha: JPEG has none), at most {@link #PROOF_MAX_WIDTH} wide. */
	static byte[] jpeg(BufferedImage img) throws IOException {
		var rgb = img;
		int w = Math.min(img.getWidth(), PROOF_MAX_WIDTH);
		int h = (int) Math.round(img.getHeight() * (w / (double) img.getWidth()));
		if (img.getType() != BufferedImage.TYPE_INT_RGB || w != img.getWidth()) rgb = scaled(img, w, h, RenderingHints.VALUE_INTERPOLATION_BILINEAR, BufferedImage.TYPE_INT_RGB);
		var writer = ImageIO.getImageWritersByFormatName("jpg").next();
		var param = writer.getDefaultWriteParam();
		param.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
		param.setCompressionQuality(0.8f);
		var baos = new ByteArrayOutputStream();
		// Proof bytes are already destined for memory. Avoid ImageIO's optional
		// disk-backed temporary stream without changing global ImageIO settings.
		try (var out = new javax.imageio.stream.MemoryCacheImageOutputStream(baos)) {
			writer.setOutput(out);
			writer.write(null, new javax.imageio.IIOImage(rgb, null, null), param);
		} finally {
			writer.dispose();
		}
		return baos.toByteArray();
	}

	static byte[] png(BufferedImage img) throws IOException {
		var baos = new ByteArrayOutputStream();
		ImageIO.write(img, "png", baos);
		return baos.toByteArray();
	}



	// Gold prefix flags the line as Soulrend; white body stays readable on any background (OSRS text
	// has a built-in shadow). Both are the player's to change (Chat messages in the config).
	static String clean(String s) {
		return s.replace('|', '\u00A6').replace('<', '\u2039').replace('>', '\u203A');
	}


	void sendChatMessage(String message) {
		sendChatLine("Soulrend", message, Tone.INFO, null);
	}

	void sendChatMessage(ChatPalette.Tone tone, String message) {
		sendChatLine("Soulrend", message, tone, null);
	}

	final ChatPalette chatPalette = ChatPalette.SOULREND;

	private static BufferedImage scaled(BufferedImage src, int w, int h, Object how, int type) {
		var img = new BufferedImage(w, h, type);
		var g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, how);
		g.drawImage(src, 0, 0, w, h, null);
		g.dispose();
		return img;
	}



	/** {@code lead}: markup already made safe (a coloured name, an icon) before the message's own colour. */
	void sendChatLine(String tag, String message, ChatPalette.Tone tone, String lead) {
		sendChatLine(tag, message, tone, lead, null);
	}

	/** {@code tail}: already-safe markup after the message. */
	void sendChatLine(String tag, String message, ChatPalette.Tone tone, String lead, String tail) {
		if (empty(message)) return;
		// A raw '|' in a chat line gets mangled by the chat pipeline (an event named
		// "The AFK Spot | July Bingo" printed as a bare "July Bingo."). Interpolated names are
		// admin-authored, so swap in the visually-identical broken bar instead. And no '<' or '>':
		// feed lines carry other players' names, which must never open a chat tag.
		var safe = clean(message);
		clientThread.invokeLater(() -> {
			// The opaque chatbox (fixed mode, or resizable with transparency off) is light parchment: the
			// default bright colours swap for dark ones there. Colours the player picked are kept.
			var opaque = opaqueChatbox();
			// The tag's colour is the site's (Settings > In-game chat), else Soulrend gold; plain text white.
			var own = opaque ? "000000" : "ffffff";
			var prefix = opaque ? "7a5600" : "ffd700";
			// Every colour in the line, whoever chose it, readable on this chatbox (ChatPalette.readable).
			var line = ChatPalette.readable("<col=" + prefix + ">[" + clean(tag) + "]</col> "
					+ (lead != null ? lead + " " : "") + "<col=" + chatPalette.text(tone, own, opaque) + ">" + safe + "</col>"
					+ (tail != null ? tail : ""), opaque);
			// addChatMessage posts to every plugin's ChatMessage subscriber. During startup/logout
			// RuneLite has neither a local player nor its varbit array yet, and a surprising number
			// of third-party subscribers assume both exist. Never inject an Soulrend line into that
			// half-initialised state: doing so can cascade into unrelated plugin exceptions and an
			// injected-client crash.
			if (!loggedIn() || client.getLocalPlayer() == null) return;
			client.addChatMessage(GAMEMESSAGE, "", line, null);
		});
	}





}
