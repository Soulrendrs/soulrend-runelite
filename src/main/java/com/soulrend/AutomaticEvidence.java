package com.soulrend;

import com.soulrend.PendingSubmissionStore.PendingSubmission;
import net.runelite.client.game.ItemStack;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.IntUnaryOperator;

/** Reuses the gameplay signals, next game frame, and durable proof store from Anvil. */
final class AutomaticEvidence {
    private static final long RULE_TTL_MS = 90_000;
    static final long EVIDENCE_FLUSH_DELAY_MS = 250;
    private static final long CA_CAPTURE_COOLDOWN_MS = 12_000;
    private static final int MAX_PENDING_FOR_SESSION = 40;

    // Retain the existing Gson wire type and test entry point.
    static final class Rule extends ObjectiveRule {
    }

    private static final class Match {
        final int event;
        final Rule rule;

        Match(int event, Rule rule) {
            this.event = event;
            this.rule = rule;
        }
    }

    private static final class BoardRules {
        final String session;
        final String character;
        final long expires;
        final String consent;
        final List<Match> matches;
        final int pending;
        final List<BingoApiClient.EventSummary> events;
        final Set<Integer> reachable;
        final long activityGeneration;
        final long evidenceGeneration;

        BoardRules(String session, String character, long expires, List<Match> matches, int pending,
                   List<BingoApiClient.EventSummary> events, Set<Integer> reachable, long activityGeneration, String consent, long evidenceGeneration) {
            this.session = session;
            this.character = character;
            this.expires = expires;
            this.matches = matches;
            this.pending = pending;
            this.events = events;
            this.reachable = reachable;
            this.activityGeneration = activityGeneration;
            this.evidenceGeneration = evidenceGeneration;
            this.consent = consent;
        }
    }

    private final SoulrendPlugin plugin;
    private final AtomicBoolean syncing = new AtomicBoolean();
    private final Map<Integer, Long> attempted = new HashMap<>(); // CA de-dup only, client thread
    private final java.util.concurrent.atomic.AtomicLong evidenceGeneration = new java.util.concurrent.atomic.AtomicLong();
    private final AtomicInteger queuedThisSync = new AtomicInteger();
    private final AtomicBoolean flushScheduled = new AtomicBoolean();
    private final AtomicInteger extraFrames = new AtomicInteger();
    private final AtomicBoolean flushAgain = new AtomicBoolean();
    private volatile BoardRules rules;
    private volatile long uploadRetryAfter;
    private final Map<Integer, Long> previewSent = new HashMap<>(); // sync worker only
    private String previewIdentity;
    private final Set<Integer> previewEvents = new HashSet<>();
    private final DuplicateHints duplicateHints = new DuplicateHints();
    private BoardRules duplicateSnapshot;
    private boolean duplicatePet;
    private int duplicateTick = -1;
    private long duplicateAt;
    private String previousHealth, healthScope; // client thread only
    private boolean wasTracking;
    private long nextHealthCheck;
    /** The tile rules are always gone for a moment after a login, a world hop or a slow answer. That is no news yet. */
    static final long MISSING_RULES_GRACE_MS = 15_000;
    private volatile long rulesMissingSince;
    // Sync runs on the worker. Bound retries for missing portraits; capture never waits for a fetch.
    private final Map<String, Long> portraitAttempts = new LinkedHashMap<String, Long>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Long> entry) {
            return size() > 256;
        }
    };

    private void prefetchPortraits(List<Match> matches) {
        int requested = 0;
        long now = System.currentTimeMillis();
        for (var match : matches) {
            String path = match.rule.icon_path;
            if (!BingoApiClient.isBingoIconPath(path) || plugin.apiClient.cachedObjectiveIcon(path) != null)
                continue;
            Long previous = portraitAttempts.get(path);
            if (previous != null && now - previous < 60_000) continue;
            portraitAttempts.put(path, now);
            plugin.apiClient.objectiveIcon(path, icon -> {});
            if (++requested >= 8) break;
        }
    }
    private final Map<String, Integer> skillTicks = new HashMap<>(); // client thread
    private final CombatCompletionWindow combatWindow = new CombatCompletionWindow(); // client thread
    private BoardRules combatSnapshot;

    AutomaticEvidence(SoulrendPlugin plugin) {
        this.plugin = plugin;
    }

    void clear() {
        synchronized (activityEpochs) {
            evidenceGeneration.incrementAndGet();
            rules = null;
            rulesMissingSince = 0;
            plugin.optimistic.clearQueue();
            activityEpochs.invalidate();
            queuedThisSync.set(0);
        }
    }

    private boolean enabled() {
        return plugin.config != null && plugin.configManager != null && plugin.apiClient != null
            && EvidenceConsent.enabled(plugin.config.automaticEvidence(), plugin.apiClient.playerToken,
                plugin.cfgGet(EvidenceConsent.KEY))
            && BingoApiClient.knownSite()
            && !plugin.apiClient.needsSignIn() && !plugin.apiClient.isAccountPaused();
    }

    void sync() {
        sync(false);
    }

    private void sync(boolean preferUpload) {
        if (!enabled()) clear();
        if (!enabled() && !plugin.bingoCompletions.enabled() && !BingoStartReminder.enabled(plugin)) {
            plugin.bingoCompletions.clear();
            return;
        }
        if (!syncing.compareAndSet(false, true)) {
            // A capture saved during a slow sync must not wait for the next periodic poll.
            if (preferUpload) {
                flushAgain.set(true);
                if (!syncing.get() && flushAgain.getAndSet(false)) flushSoon();
            }
            return;
        }
        try {
            refreshAndRetry(preferUpload);
        } finally {
            syncing.set(false);
            if (flushAgain.getAndSet(false)) flushSoon();
        }
    }

    private void refreshAndRetry(boolean preferUpload) {
        long generation = evidenceGeneration.get();
        String token = plugin.apiClient.playerToken;
        String character = plugin.apiClient.getCurrentRsn();
        if (token == null || token.isBlank() || character == null || character.isBlank()) {
            clear();
            plugin.bingoCompletions.clear();
            return;
        }
        String session = DiskFiles.fingerprint(token);
        String consent = plugin.cfgGet(EvidenceConsent.KEY);
        if (plugin.bingoCompletions.enabled()) plugin.bingoCompletions.useScope(session, character);
        else plugin.bingoCompletions.clear();
        long refreshActivityGeneration = activityEpochs.generation();
        var snapshot = rules;
        boolean fast = preferUpload && snapshot != null && sameConsent(snapshot.session, snapshot.character, snapshot.consent, snapshot.evidenceGeneration)
            && System.currentTimeMillis() < snapshot.expires;
        List<BingoApiClient.EventSummary> events;
        var matches = new ArrayList<Match>();
        var reachable = new HashSet<Integer>();
        if (fast) {
            // The server still validates membership, event state and every capture.
            // Use only a previously authorized, unexpired board snapshot for prompt uploads.
            events = snapshot.events;
            matches.addAll(snapshot.matches);
            reachable.addAll(snapshot.reachable);
        } else {
            var response = plugin.apiClient.bingoEvents(token, character);
            if (response == null || response.events == null) return;
            events = response.events;
            plugin.bingoStartReminder.showDue(plugin, events, token, character);
            plugin.eventStarts.observe(response, token, character);
            if (plugin.bingoCompletions.enabled()) {
                plugin.bingoCompletions.poll(events, token, session, character);
                plugin.bingoCompletions.announceEnds(response, session, character);
            }
            if (!sameConsent(session, character, consent, generation)) {
                clear();
                return;
            }
            // Every eligible event has its own authorized rule set. Rotating or
            // truncating this list silently misses non-repeatable drops and clears.
            var visited = new HashSet<Integer>();
            String identity = session + ":" + character;
            if (!identity.equals(previewIdentity)) { previewIdentity = identity; previewSent.clear(); previewEvents.clear(); }
            for (var event : events) {
                if (!sameConsent(session, character, consent, generation)) break;
                if (event == null || event.id <= 0 || !visited.add(event.id)) continue;
                if (!"active".equals(event.status) || event.characters == null
                    || event.characters.stream().noneMatch(name -> Rsn.same(character, name))) continue;
                boolean liveStats = plugin.config.liveStatPreview();
                var rulesResponse = plugin.apiClient.evidenceRules(event.id, token, character, liveStats);
                if (rulesResponse == null || rulesResponse.rules == null) continue;
                reachable.add(event.id);
                if (sameConsent(session, character, consent, generation)) {
                    long now = System.currentTimeMillis();
                    if (liveStats && plugin.config.liveStatPreview() && rulesResponse.live_metrics != null
                            && now - previewSent.getOrDefault(event.id, 0L) >= 15_000) {
                        var samples = plugin.sessionGains.liveSamples(character, token, rulesResponse.live_metrics, now);
                        if (!samples.isEmpty() || previewEvents.contains(event.id)) {
                            previewSent.put(event.id, now);
                            if (sameConsent(session, character, consent, generation) && plugin.config.liveStatPreview()) {
                                int status = plugin.apiClient.liveStatPreview(event.id, token, character, samples);
                                if (status == 200) {
                                    if (samples.isEmpty()) previewEvents.remove(event.id);
                                    else previewEvents.add(event.id);
                                }
                            }
                        }
                    } else if (!plugin.config.liveStatPreview() && previewEvents.contains(event.id)) {
                        if (plugin.apiClient.liveStatPreview(event.id, token, character, Map.of()) == 200) previewEvents.remove(event.id);
                    }
                }
                for (var rule : rulesResponse.rules) {
                    if (rule != null && rule.tile > 0) matches.add(new Match(event.id, rule));
                }
            }
        }
        if (!sameConsent(session, character, consent, generation)) {
            clear();
            return;
        }
        var pending = plugin.pendingSubmissionStore.loadAndDiscardUnauthorized(session, consent);
        int sent = 0;
        boolean progressUploaded = false;
        var completedEvents = new HashSet<Integer>();
        var changedPins = new HashSet<Integer>();
        int held = (int) pending.stream().filter(proof -> !proof.manualOnly && proof.belongsTo(session, character)).count();
        for (var proof : pending) {
            if (proof.manualOnly || !proof.belongsTo(session, character) || !EvidenceConsent.permitsPending(session, consent, proof.consentMarker)) continue;
            if (proof.inferredDuplicate && !plugin.config.unclearDrops().sends()) {
                plugin.pendingSubmissionStore.remove(proof);
                plugin.optimistic.settled(proof.runeliteCaptureId, proof.runeliteSession, proof.capturedRsn, proof.eventId, proof.tileId);
                continue;
            }
            if (System.currentTimeMillis() < uploadRetryAfter) break;
            if (sent >= 32 || !Rsn.same(character, proof.capturedRsn) || !sameConsent(session, character, consent, generation)
                || !reachable.contains(proof.eventId)) continue;
            ++sent;
            var screenshot = plugin.pendingSubmissionStore.readScreenshot(proof);
            if (!sameConsent(session, character, consent, generation)) break;
            if (screenshot == null) {
                plugin.pendingSubmissionStore.remove(proof);
                plugin.optimistic.settled(proof.runeliteCaptureId, proof.runeliteSession, proof.capturedRsn, proof.eventId, proof.tileId);
                held--;
                continue;
            }
            try {
                var upload = plugin.apiClient.uploadEvidence(proof, token, screenshot,
                    plugin.proofKillcams != null && plugin.config.killcams() && plugin.proofKillcams.filmed(proof.runeliteCaptureId));
                int status = upload.httpStatus;
                if (status >= 200 && status < 300 && sameConsent(session, character, consent, generation)) {
                    if (upload.killcamWanted && plugin.proofKillcams != null)
                        plugin.proofKillcams.accepted(proof.eventId, proof.runeliteCaptureId, session);
                    // A small individual observation updates the website's
                    // progress bar; printing every +1 kill/drop would flood chat.
                    String message = null;
                    if ("tracking".equals(upload.proofStatus)) {
                        var event = events.stream().filter(row -> row.id == proof.eventId).findFirst().orElse(null);
                        boolean shown = event != null && upload.progress != null && upload.progress.id == proof.tileId
                            && plugin.bingoCompletions.announceUploadedProgress(event, upload.participation,
                                upload.progress, session, character);
                        // Older servers and retry receipts still use the authoritative board feed.
                        if (!shown) progressUploaded = true;
                    } else if ("approved".equals(upload.proofStatus)) {
                        progressUploaded = true; // also check unlocks and team victory
                        completedEvents.add(proof.eventId);
                        if (upload.completion != null && upload.completion.id == proof.tileId) {
                            events.stream().filter(event -> event.id == proof.eventId).findFirst()
                                .ifPresent(event -> plugin.bingoCompletions.announceUploadedCompletion(
                                    event, upload.participation, upload.completion, session, character));
                        }
                    } else if ("pending".equals(upload.proofStatus)) message = "Bingo evidence sent for review.";
                    else if ("rejected".equals(upload.proofStatus)) message = "Bingo evidence was rejected. See the website.";
                    if ("approved".equals(upload.proofStatus) && !plugin.bingoCompletions.enabled()) {
                        message = "Bingo objective completed automatically.";
                    }
                    if (message != null) plugin.sendChatMessage(ChatPalette.Tone.DONE, message);
                    // An acknowledged upload may change progress or review state
                    // even without WebSockets, enabled popups, or pinned tiles.
                    plugin.requestSidebarProgressRefresh(token, character);
                }
                if ((status >= 200 && status < 300) || status == 400 || status == 404 || status == 413) {
                    // Only definitive bad-input/size responses are held for manual review.
                    // A lost event/character authorization still deletes the queued capture.
                    boolean retained = (status == 400 || status == 413) && plugin.config.unclearDrops().keeps()
                        && sameConsent(session, character, consent, generation)
                        && plugin.pendingSubmissionStore.retainForManualReview(proof, "Automatic evidence could not be accepted");
                    if (!retained) plugin.pendingSubmissionStore.remove(proof);
                    plugin.optimistic.settled(proof.runeliteCaptureId, proof.runeliteSession, proof.capturedRsn, proof.eventId, proof.tileId);
                    if (plugin.tileTracker != null && plugin.tileTracker.tracks(proof.tileId)) changedPins.add(proof.tileId);
                    held--;
                }
                if (status == 409) {
                    // The team's uploads are paused for now (site sends 409 uploads_paused).
                    // Keep every queued capture and try again later (issue #106).
                    uploadRetryAfter = System.currentTimeMillis() + 120_000L;
                    break;
                }
                if (status == 401 || status == 403 || status == 429 || status >= 500) {
                    uploadRetryAfter = System.currentTimeMillis() + 60_000L;
                    break;
                }
            } catch (IOException e) {
                uploadRetryAfter = System.currentTimeMillis() + 30_000L;
                break; // Leave stable capture IDs on disk for the next retry pass.
            }
        }
        if (!changedPins.isEmpty() && sameConsent(session, character, consent, generation))
            plugin.tileTracker.refreshTiles(changedPins);
        if (progressUploaded && plugin.bingoCompletions.enabled()) {
            plugin.bingoCompletions.poll(events, token, session, character);
        }
        // Rules were fetched before uploads. Re-read only affected boards so a
        // completed parent does not leave its children untracked for another poll.
        for (int eventId : completedEvents) {
            if (!sameConsent(session, character, consent, generation)) break;
            matches.removeIf(match -> match.event == eventId);
            var response = plugin.apiClient.evidenceRules(eventId, token, character);
            if (response != null && response.rules != null) {
                for (var rule : response.rules) {
                    if (rule != null && rule.tile > 0) matches.add(new Match(eventId, rule));
                }
            }
        }
        if (sameConsent(session, character, consent, generation)) {
            prefetchPortraits(matches);
            synchronized (activityEpochs) {
                if (!sameConsent(session, character, consent, generation)) {
                    clear();
                    return;
                }
                var previous = rules;
                long now = System.currentTimeMillis();
                if (previous == null || now >= previous.expires) activityEpochs.reset();
                var allowed = new HashSet<ActivityRuleEpochs.Entry>();
                for (var match : matches) {
                    if ("activity".equals(match.rule.kind) &&
                        ActivityEvidenceContract.validEpoch(match.rule.activity_epoch))
                        allowed.add(new ActivityRuleEpochs.Entry(match.event, match.rule.tile, match.rule.activity_epoch));
                }
                // A fast upload sync must not turn old rules into a new
                // authorization after loading/hop. An in-flight full refresh
                // also retains its original generation, even if it finishes later.
                long activityGeneration = fast ? snapshot.activityGeneration : refreshActivityGeneration;
                if (activityEpochs.isCurrent(activityGeneration))
                    activityEpochs.retain(session, character, allowed);
                rules = new BoardRules(session, character,
                    fast ? snapshot.expires : now + RULE_TTL_MS,
                    List.copyOf(matches), held, List.copyOf(events), Set.copyOf(reachable), activityGeneration, consent, generation);
                queuedThisSync.set(0);
            }
        }
    }

    private boolean sameConsent(String session, String character, String consent, long generation) {
        return evidenceGeneration.get() == generation && sameSession(session, character) && java.util.Objects.equals(consent, plugin.cfgGet(EvidenceConsent.KEY));
    }

    private boolean sameSession(String session, String character) {
        return enabled() && plugin.loggedIn() && Rsn.same(character, plugin.apiClient.getCurrentRsn())
            && session.equals(DiskFiles.fingerprint(plugin.apiClient.playerToken));
    }

    private BoardRules ready() {
        var snapshot = rules;
        if (snapshot == null || System.currentTimeMillis() >= snapshot.expires
            || snapshot.pending >= MAX_PENDING_FOR_SESSION || !plugin.loggedIn()
            || plugin.statsAreArtificial() || !sameConsent(snapshot.session, snapshot.character, snapshot.consent, snapshot.evidenceGeneration)
            || !Rsn.same(snapshot.character, plugin.getLocalPlayerName())) return null;
        return snapshot;
    }

    /** Whether fights are worth filming: the player switched killcams on and a tile still needs a kill or drop. */
    boolean wantsKillcams() {
        if (plugin.config == null || !plugin.config.killcams()) return false;
        var snapshot = ready();
        return snapshot != null && snapshot.matches.stream().anyMatch(match -> ProofKillcams.fromFight(match.rule.kind, "npc"));
    }

    /** Off the game thread. The film goes out only as the device that sent its proof. */
    void sendKillcam(int event, String capture, String session, KillcamClip clip) throws IOException {
        String token = plugin.apiClient.playerToken;
        java.util.function.BooleanSupplier allowed = () -> enabled() && plugin.config.killcams()
            && token.equals(plugin.apiClient.playerToken) && session.equals(DiskFiles.fingerprint(token));
        if (token == null || !allowed.getAsBoolean()) return;
        plugin.apiClient.sendKillcam("/api/runelite/v1/events/" + event + "/captures/" + capture + "/killcam", token, allowed, clip);
    }

    private final ActivityRuleEpochs activityEpochs = new ActivityRuleEpochs();

    void clearActivityObservations() {
        duplicateHints.clear();
        duplicateSnapshot = null;
        duplicateTick = -1;
        activityEpochs.invalidate();
    }

    /** Own game-generated messages only. Release-off unless explicitly opted in by the development launcher. */
    void activityMessage(String plain) {
        if (!ActivityEvidenceContract.uploadEnabled()) return;
        synchronized (activityEpochs) {
            captureActivityMessage(plain);
        }
    }

    private void captureActivityMessage(String plain) {
        var snapshot = ready();
        if (snapshot == null || !activityEpochs.isCurrent(snapshot.activityGeneration)) {
            activityEpochs.reset();
            return;
        }
        var signal = ActivityObjectiveSignals.parse(plain);
        if (signal == null) return;
        var candidates = new ArrayList<ActivityRuleEpochs.Entry>();
        for (var match : snapshot.matches) {
            if (match.rule.matchesActivity(signal))
                candidates.add(new ActivityRuleEpochs.Entry(match.event, match.rule.tile, match.rule.activity_epoch));
        }
        var eligible = activityEpochs.observe(snapshot.session, snapshot.character, signal, candidates);
        var captures = new ArrayList<PendingSubmission>();
        UUID id = UUID.randomUUID();
        for (var match : snapshot.matches) {
            if (!match.rule.matchesActivity(signal) || !eligible.contains(
                new ActivityRuleEpochs.Entry(match.event, match.rule.tile, match.rule.activity_epoch))) continue;
            var proof = prepare(snapshot, match, id.toString(),
                ActivityObjectiveSignals.IDS.get(signal.activity), 1, "counter:" + signal.count, false);
            if (proof != null) {
                proof.activityEvidence = ActivityEvidenceContract.prepare(id, signal);
                proof.activityEpoch = match.rule.activity_epoch;
                proof.evidenceName = match.rule.objective_name;
                if (proof.activityEvidence != null) captures.add(proof);
            }
        }
        capture(snapshot, captures);
    }

    void drop(Collection<ItemStack> items, String source) {
        drop(ready(), items, source, System.currentTimeMillis());
    }

    /** Bind a delayed client-only NPC observation to its original authorized rule snapshot. */
    Runnable deferredNpcDrop(Collection<ItemStack> items) {
        var snapshot = ready();
        if (snapshot == null || items == null || items.isEmpty()) return null;
        var observed = new ArrayList<ItemStack>();
        for (var item : items) if (item != null && item.getId() > 0 && item.getQuantity() > 0)
            observed.add(new ItemStack(item.getId(), item.getQuantity()));
        if (observed.isEmpty()) return null;
        long observedAt = System.currentTimeMillis();
        return () -> {
            // Never match delayed loot to newly authorized rules or another session.
            if (ready() == snapshot) drop(snapshot, observed, "npc", observedAt);
        };
    }

    private void drop(BoardRules snapshot, Collection<ItemStack> items, String source, long observedAt) {
        if (snapshot == null || items == null || items.isEmpty()) return;
        var quantities = lootQuantities(items, id -> {
            var definition = plugin.itemManager.getItemComposition(id);
            return definition != null && definition.getNote() != -1 ? definition.getLinkedNoteId() : id;
        });
        var captures = new ArrayList<PendingSubmission>();
        var captureId = UUID.randomUUID().toString();
        var rawStacks = new ArrayList<int[]>();
        boolean advanced = ("npc".equals(source) || "event".equals(source))
            && snapshot.matches.stream().anyMatch(match -> match.rule.isItemBatch());
        if (advanced && items.size() <= ItemBatchContract.MAX_STACKS) {
            for (var item : items) {
                if (item.getId() > 0 && item.getQuantity() > 0)
                    rawStacks.add(new int[]{item.getId(), item.getQuantity()});
            }
        }
        IntUnaryOperator resolve = id -> {
            var definition = plugin.itemManager.getItemComposition(id);
            if (definition == null) return 0;
            return definition.getNote() != -1 ? definition.getLinkedNoteId() : id;
        };
        for (var match : snapshot.matches) {
            if (match.rule.isItemBatch() && advanced && !rawStacks.isEmpty()) {
                var payload = AdvancedLootRule.prepare(UUID.fromString(captureId), match.rule, source, rawStacks, resolve);
                if (payload != null) {
                    long units = 0;
                    for (var row : payload.getAsJsonArray("stacks"))
                        units += row.getAsJsonArray().get(1).getAsInt();
                    var proof = prepare(snapshot, match, captureId, 0,
                        (int) Math.min(Integer.MAX_VALUE, units), source, false);
                    if (proof != null) {
                        proof.itemBatch = payload;
                        proof.evidenceName = "Loot batch";
                        captures.add(proof);
                    }
                }
            } else if (match.rule.matchesDrop(quantities, source)) {
                var proof = prepare(snapshot, match, captureId, match.rule.item_id,
                    quantities.get(match.rule.item_id), source, false);
                if (proof != null) captures.add(proof);
            }
        }
        for (var proof : captures) proof.timestamp = observedAt;
        capture(snapshot, captures);
    }

    /** Retain exact-ID rules while also crediting the base ID of a noted drop. */
    static Map<Integer, Integer> lootQuantities(Collection<ItemStack> items, IntUnaryOperator unnote) {
        var counts = new HashMap<Integer, Integer>();
        for (var item : items) {
            int id = item.getId();
            if (id <= 0 || item.getQuantity() <= 0) continue;
            addQuantity(counts, id, item.getQuantity());
            int base = unnote.applyAsInt(id);
            if (base > 0 && base != id) addQuantity(counts, base, item.getQuantity());
        }
        return counts;
    }

    private static void addQuantity(Map<Integer, Integer> counts, int id, int quantity) {
        counts.merge(id, quantity, (first, second) ->
            (int) Math.min(Integer.MAX_VALUE, (long) first + second));
    }

    void npcKill(int npcId) {
        npcKill(ready(), npcId, System.currentTimeMillis());
    }

    /** Delayed client-only observations must never match newly authorized rules. */
    Runnable deferredNpcKill(int npcId) {
        var snapshot = ready();
        if (snapshot == null || npcId <= 0) return null;
        long observedAt = System.currentTimeMillis();
        return () -> {
            if (ready() == snapshot) npcKill(snapshot, npcId, observedAt);
        };
    }

    private void npcKill(BoardRules snapshot, int npcId, long observedAt) {
        if (snapshot == null || npcId <= 0) return;
        var captures = new ArrayList<PendingSubmission>();
        var captureId = UUID.randomUUID().toString();
        for (var match : snapshot.matches) {
            if (match.rule.matchesNpc(npcId)) {
                var proof = prepare(snapshot, match, captureId, npcId, 1, "", false);
                if (proof != null) {
                    proof.timestamp = observedAt;
                    captures.add(proof);
                }
            }
        }
        capture(snapshot, captures);
    }

    boolean hasGatheringRules() {
        var snapshot = rules;
        return snapshot != null && snapshot.matches.stream().anyMatch(match -> "gain".equals(match.rule.kind));
    }

    void observeSkill(String skill, int tick) {
        String key = skill.toLowerCase(Locale.ROOT);
        if (ObjectiveRule.GATHERING_SKILLS.contains(key)) skillTicks.put(key, tick);
    }

    void clearSkillObservations() {
        skillTicks.clear();
    }

    static String gatheringSkill(Map<String, Integer> skillTicks, int tick) {
        String eligible = null;
        for (var entry : skillTicks.entrySet()) {
            if (entry.getValue() != tick) continue;
            if (eligible != null) return null; // Cannot attribute one change to two skills.
            eligible = entry.getKey();
        }
        return eligible;
    }

    /** Called only after the fork's bank, trade, shop, storage and pickup guards pass. */
    void gathering(Map<Integer, Integer> before, Map<Integer, Integer> after, int tick) {
        var snapshot = ready();
        String skill = gatheringSkill(skillTicks, tick);
        if (snapshot == null || skill == null) return;
        var gains = new HashMap<Integer, Integer>();
        after.forEach((id, count) -> {
            int increase = count - before.getOrDefault(id, 0);
            if (increase > 0) gains.put(id, increase);
        });
        var captures = new ArrayList<PendingSubmission>();
        var captureId = UUID.randomUUID().toString();
        for (var match : snapshot.matches) {
            if (match.rule.matchesGain(skill, gains)) {
                var id = match.rule.item_id;
                var proof = prepare(snapshot, match, captureId, id, gains.get(id), skill, false);
                if (proof != null) captures.add(proof);
            }
        }
        capture(snapshot, captures);
    }

    /** A positive aggregate can identify a full batch only when every distinct task accounts for it. */
    static List<String> confirmedCombatTasks(List<SoulrendPlugin.PendingCaTask> tasks, int pointGain) {
        if (pointGain < 0) return List.of();
        var unique = new LinkedHashMap<String, CombatAchievementTier>();
        for (var task : tasks) {
            if (task.task == null || task.task.isBlank() || task.tier == null) continue;
            var name = task.task.strip().toLowerCase(Locale.ROOT);
            var previous = unique.putIfAbsent(name, task.tier);
            if (previous != null && previous != task.tier) return List.of();
        }
        int allNewPoints = unique.values().stream().mapToInt(tier -> tier.ordinal() + 1).sum();
        return pointGain == 0 || pointGain == allNewPoints ? List.copyOf(unique.keySet()) : List.of();
    }

    void combatBatch(List<SoulrendPlugin.PendingCaTask> tasks, boolean initialized, int before, int after) {
        var snapshot = ready();
        if (snapshot == null || !initialized) return;
        var captures = new ArrayList<PendingSubmission>();
        boolean repeat = after == before;
        for (var task : confirmedCombatTasks(tasks, after - before)) {
            var captureId = UUID.randomUUID().toString();
            for (var match : snapshot.matches) {
                Integer taskId = match.rule.matchingTaskId(task, repeat);
                if (taskId != null) {
                    var proof = prepare(snapshot, match, captureId, taskId, 1, "", repeat);
                    if (proof != null) captures.add(proof);
                }
            }
        }
        capture(snapshot, captures);
    }

    void clearCombatObservations() {
        combatWindow.clear();
        combatSnapshot = null;
    }

    private static boolean hasCombatRules(BoardRules snapshot) {
        return snapshot != null && snapshot.matches.stream().anyMatch(m -> m.rule.combatRule());
    }

    /** Only the two explicit trusted game-message channels call this method. */
    void combatLine(String line, boolean raidNotification, int tick) {
        var snapshot = ready();
        if (!hasCombatRules(snapshot)) {
            clearCombatObservations();
            return;
        }
        if (combatSnapshot != snapshot) {
            clearCombatObservations();
            combatSnapshot = snapshot;
        }
        // Raid notification messages may only carry raid summaries, never the identity/count.
        combatWindow.offer(line, raidNotification, tick);
    }

    void finishCombatTick(int tick) {
        var snapshot = ready();
        if (!hasCombatRules(snapshot) || combatSnapshot != snapshot) {
            clearCombatObservations();
            return;
        }
        var completion = combatWindow.finish(tick);
        if (completion == null) return;
        // Deathless and invocation requirements stay manual until their trusted
        // run-lifetime and final-summary adapters pass live verification.
        var captures = new ArrayList<PendingSubmission>();
        var id = UUID.randomUUID();
        var payload = CombatEvidenceContract.encode(id, completion);
        for (var match : snapshot.matches) {
            if (!match.rule.matchesCombat(completion)) continue;
            var proof = prepare(snapshot, match, id.toString(), 0, 1, "combat", false);
            if (proof != null) {
                proof.combatFact = payload;
                proof.evidenceName = completion.activity + " clear";
                captures.add(proof);
            }
        }
        capture(snapshot, captures);
    }

    private boolean duplicateEnabled() {
        return plugin.config.unclearDrops().keeps();
    }

    void observeDuplicateSource(String npc) {
        if (ready() != null && duplicateEnabled())
            duplicateHints.npc(plugin.getLocalPlayerName(), plugin.apiClient.playerToken, plugin.client.getTickCount(), npc);
    }

    void observeDuplicateEvent(String name) {
        if (ready() != null && duplicateEnabled())
            duplicateHints.event(plugin.getLocalPlayerName(), plugin.apiClient.playerToken, plugin.client.getTickCount(), name);
    }

    void observeDuplicateSkill(String skill) {
        if (ready() != null && duplicateEnabled())
            duplicateHints.skill(plugin.getLocalPlayerName(), plugin.apiClient.playerToken, plugin.client.getTickCount(), skill);
    }

    void saveDuplicateSignal(boolean pet) {
        var snapshot = ready();
        if (snapshot == null || !duplicateEnabled()) return;
        int tick = plugin.client.getTickCount();
        // Loot and skill events may follow the game message within the same tick.
        // Never combine simultaneous independent guesses into a single automatic proof.
        if (duplicateSnapshot != null && duplicateTick == tick) {
            if (duplicatePet != pet) {
                duplicateSnapshot = null;
                saveUncertainSignal("Multiple duplicate messages — identify manually");
            }
            return;
        }
        duplicateSnapshot = snapshot;
        duplicatePet = pet;
        duplicateTick = tick;
        duplicateAt = System.currentTimeMillis();
    }

    void finishDuplicateTick(int tick) {
        var snapshot = duplicateSnapshot;
        if (snapshot == null || tick <= duplicateTick) return;
        duplicateSnapshot = null;
        if (tick > duplicateTick + 2 || !duplicateEnabled()
                || !sameConsent(snapshot.session, snapshot.character, snapshot.consent, snapshot.evidenceGeneration)) return;
        var candidate = duplicateHints.inferCandidate(snapshot.character, plugin.apiClient.playerToken, duplicateTick, duplicatePet);
        String kind = duplicatePet ? "Duplicate pet" : "Duplicate Champion's scroll";
        if (candidate != null && plugin.config.unclearDrops().sends() && ready() == snapshot) {
            var captures = new ArrayList<PendingSubmission>();
            String id = UUID.randomUUID().toString();
            for (var match : snapshot.matches) {
                var rule = match.rule;
                if (!rule.duplicate_review || rule.item_id == null || rule.item_id <= 0
                    || rule.quantity != null && rule.quantity != 1) continue;
                var definition = plugin.itemManager.getItemComposition(rule.item_id);
                if (!candidate.matches(rule.item_id, definition == null ? null : definition.getName())) continue;
                String source = "gain".equals(rule.kind) ? candidate.skill : candidate.source;
                boolean allowed = "gain".equals(rule.kind) ? rule.matchesGain(source, Map.of(rule.item_id, 1))
                    : rule.matchesDrop(Map.of(rule.item_id, 1), source);
                if (!allowed) continue;
                var proof = prepare(snapshot, match, id, rule.item_id, 1, source, false);
                if (proof != null) {
                    proof.inferredDuplicate = true;
                    proof.timestamp = duplicateAt;
                    proof.evidenceName = "Inferred: " + candidate.name;
                    captures.add(proof);
                }
            }
            if (!captures.isEmpty()) { capture(snapshot, captures); return; }
        }
        saveUncertainSignal(kind + (candidate == null ? " — identify manually" :
            " — possible " + candidate.name + " (manual verification required)"));
    }

    void checkTrackingHealth() {
        long now = System.currentTimeMillis();
        if (now < nextHealthCheck) return;
        nextHealthCheck = now + 3000;
        if (!plugin.loggedIn() || plugin.apiClient == null) {
            wasTracking = false;
            previousHealth = healthScope = null;
            return;
        }
        String scope = DiskFiles.fingerprint(plugin.apiClient.playerToken) + ":" + plugin.getLocalPlayerName();
        if (!java.util.Objects.equals(scope, healthScope)) {
            healthScope = scope;
            previousHealth = null;
            wasTracking = false;
        }
        var snapshot = rules;
        boolean missing = snapshot == null || now >= snapshot.expires;
        if (!missing) rulesMissingSince = 0;
        else if (rulesMissingSince == 0) rulesMissingSince = now;
        String reason;
        if (plugin.apiClient.needsSignIn()) reason = "Sign in again";
        else if (plugin.apiClient.isAccountPaused()) reason = "Paused for this character";
        else if (!enabled()) reason = "Bingo screenshots are off";
        else if (plugin.statsAreArtificial()) reason = "This world doesn't count";
        else if (missing) {
            if (now - rulesMissingSince < MISSING_RULES_GRACE_MS) return;
            reason = "No connection to Soulrend";
        }
        else if (snapshot.pending + queuedThisSync.get() >= MAX_PENDING_FOR_SESSION) reason = "Too many screenshots are waiting to be sent";
        else if (snapshot.events.stream().anyMatch(event -> event != null && "active".equals(event.status)
                 && !snapshot.reachable.contains(event.id))) reason = "Some of your bingo tiles could not be loaded";
        else if (snapshot.matches.isEmpty()) reason = null; // No objectives is normal.
        else reason = null;
        if (reason == null && snapshot != null && !snapshot.matches.isEmpty()) {
            if (previousHealth != null && wasTracking) trackingBanner(null);
            wasTracking = true;
        } else if (wasTracking && reason != null && !reason.equals(previousHealth)) {
            trackingBanner(reason);
        }
        previousHealth = reason;
    }

    private void trackingBanner(String problem) {
        plugin.clogBanner.bingoCards.offer(trackingCard(problem));
    }

    /** No problem means that tracking works again. */
    static BingoBannerQueue.Card trackingCard(String problem) {
        var card = new BingoBannerQueue.Card("tracking-health", problem == null ? "Your drops are tracked again" : problem,
            null, problem == null ? "" : "Until then the plugin may miss your drops", false, () -> {}, 0, null, null);
        card.heading = problem == null ? "Tracking works again!" : "Tracking has a problem";
        card.about = null;
        card.warning = problem != null;
        return card;
    }

    void saveUncertainSignal(String reason) {
        var snapshot = ready();
        if (snapshot == null || !plugin.config.unclearDrops().keeps()) return;
        // Only active authorized events with a drop/acquisition rule. Never
        // guess an item, target tile, quantity credit or team from an ambiguous signal.
        var events = new java.util.LinkedHashMap<Integer, String>();
        for (var match : snapshot.matches) {
            if ("drop".equals(match.rule.kind) || "gain".equals(match.rule.kind) || match.rule.isItemBatch())
                events.put(match.event, match.rule.verification_codeword);
        }
        if (events.isEmpty()) return;
        long at = System.currentTimeMillis();
        plugin.onEvidenceFrame(image -> {
            if (!plugin.config.unclearDrops().keeps() || !sameConsent(snapshot.session, snapshot.character,
                    snapshot.consent, snapshot.evidenceGeneration)) return;
            try {
                for (var event : events.entrySet()) {
                    if (!plugin.config.unclearDrops().keeps() || !sameConsent(snapshot.session, snapshot.character,
                            snapshot.consent, snapshot.evidenceGeneration)) break;
                    var proof = new PendingSubmission();
                    proof.runeliteCaptureId = UUID.randomUUID().toString();
                    proof.runeliteSession = snapshot.session;
                    proof.consentMarker = snapshot.consent;
                    proof.capturedRsn = snapshot.character;
                    proof.eventId = event.getKey();
                    proof.verificationCodeword = event.getValue();
                    proof.tileId = 0;
                    proof.amount = 1;
                    proof.timestamp = at;
                    proof.evidenceKind = "uncertain";
                    proof.manualOnly = true;
                    proof.manualReason = reason;
                    byte[] screenshot = SoulrendPlugin.jpeg(EvidenceCaptureCard.stamp(image, at, event.getValue(), event.getKey()));
                    if (plugin.pendingSubmissionStore.save(proof, screenshot) != null
                            && !sameConsent(snapshot.session, snapshot.character, snapshot.consent, snapshot.evidenceGeneration))
                        plugin.pendingSubmissionStore.remove(proof);
                }
            } catch (IOException ignored) { }
        });
    }

    private PendingSubmission prepare(BoardRules snapshot, Match match, String captureId,
                                      int evidenceId, int quantity, String source, boolean repeat) {
        long now = System.currentTimeMillis();
        boolean cumulative = "drop".equals(match.rule.kind) || "gain".equals(match.rule.kind)
            || "npc_kill".equals(match.rule.kind) || match.rule.isItemBatch() || match.rule.combatRule() || "activity".equals(match.rule.kind)
            || ("ca".equals(match.rule.kind) && match.rule.ca_targets != null);
        if (cumulative) {
            // Repeated drops/kills are distinct legitimate observations:
            // cooldown-based suppression would silently lose cumulative gains.
            if (queuedThisSync.incrementAndGet() + snapshot.pending > MAX_PENDING_FOR_SESSION) {
                queuedThisSync.decrementAndGet();
                return null;
            }
        } else {
            attempted.values().removeIf(at -> now - at >= CA_CAPTURE_COOLDOWN_MS);
            if (attempted.size() >= MAX_PENDING_FOR_SESSION - snapshot.pending
                || attempted.putIfAbsent(match.rule.tile, now) != null) return null;
        }
        var pending = new PendingSubmission();
        pending.runeliteCaptureId = captureId;
        pending.runeliteSession = snapshot.session;
        pending.consentMarker = snapshot.consent;
        pending.capturedRsn = snapshot.character;
        pending.eventId = match.event;
        pending.tileId = match.rule.tile;
        pending.evidenceKind = match.rule.kind;
        pending.evidenceId = evidenceId;
        pending.amount = quantity;
        pending.evidenceSource = source;
        pending.evidenceRepeat = repeat;
        pending.label = "Bingo evidence";
        pending.objectiveName = match.rule.objective_name;
        pending.verificationCodeword = match.rule.verification_codeword;
        pending.evidenceIconPath = match.rule.icon_path;
        if ("npc_kill".equals(pending.evidenceKind)) {
            pending.evidenceName = match.rule.npcNameFor(evidenceId);
            pending.evidenceIconPath = match.rule.npcArtworkFor(evidenceId);
        } else if ("ca".equals(pending.evidenceKind)) {
            pending.evidenceName = match.rule.taskNameFor(evidenceId);
        } else if ("drop".equals(pending.evidenceKind) || "gain".equals(pending.evidenceKind)) {
            var item = plugin.itemManager.getItemComposition(evidenceId);
            if (item != null) pending.evidenceName = item.getName();
        }
        pending.timestamp = now;
        return pending;
    }

    private void capture(BoardRules snapshot, List<PendingSubmission> captures) {
        if (captures.isEmpty()) return;
        if (plugin.proofKillcams != null && plugin.client.isClientThread()) plugin.proofKillcams.captured(plugin.client, captures);
        // ItemManager can render immediately on the client thread. Snapshot each
        // distinct item once; don't block a capture on an asynchronously loaded sprite.
        var itemIcons = new HashMap<Integer, javax.swing.Icon>();
        if (plugin.client.isClientThread()) {
            for (var proof : captures) {
                if (proof.evidenceId <= 0 || !("drop".equals(proof.evidenceKind) || "gain".equals(proof.evidenceKind))
                    || itemIcons.containsKey(proof.evidenceId)) continue;
                javax.swing.Icon icon = null;
                try {
                    icon = EvidenceCaptureCard.snapshotItemIcon(plugin.itemManager.getImage(proof.evidenceId));
                } catch (RuntimeException ignored) {
                    // A missing cosmetic sprite must not prevent proof capture.
                }
                itemIcons.put(proof.evidenceId, icon);
            }
        }
        java.util.function.Consumer<java.awt.image.BufferedImage> store = image -> {
            if (!sameConsent(snapshot.session, snapshot.character, snapshot.consent, snapshot.evidenceGeneration)) return;
            try {
                boolean saved = false;
                for (var proof : captures) {
                    if (!sameConsent(snapshot.session, snapshot.character, snapshot.consent, snapshot.evidenceGeneration)) break;
                    if (proof.inferredDuplicate && !plugin.config.unclearDrops().sends()) continue;
                    if ("activity".equals(proof.evidenceKind) && !activityEpochs.isCurrent(snapshot.activityGeneration)) continue;
                    var card = EvidenceCaptureCard.forProof(proof);
                    card.icon = card.itemId > 0 ? itemIcons.get(card.itemId) : null;
                    if (card.icon == null) card.icon = plugin.apiClient.cachedObjectiveIcon(card.iconPath);
                    byte[] screenshot = SoulrendPlugin.jpeg(EvidenceCaptureCard.annotate(image, card, proof));
                    if ("activity".equals(proof.evidenceKind) && !activityEpochs.isCurrent(snapshot.activityGeneration)) continue;
                    if (!sameConsent(snapshot.session, snapshot.character, snapshot.consent, snapshot.evidenceGeneration)) break;
                    if (plugin.pendingSubmissionStore.save(proof, screenshot) != null) {
                        if (!sameConsent(snapshot.session, snapshot.character, snapshot.consent, snapshot.evidenceGeneration)) {
                            plugin.pendingSubmissionStore.remove(proof);
                            break;
                        }
                        saved = true;
                        plugin.optimistic.queued(proof.runeliteCaptureId, snapshot.session, snapshot.character,
                            proof.eventId, proof.tileId, System.currentTimeMillis());
                    }
                }
                if (saved) flushSoon();
            } catch (IOException ignored) {
                // No evidence file was committed. Never send a capture without an image.
            }
        };
        boolean doubleFrame = plugin.config.twoFrameEvidence() && captures.stream().anyMatch(proof ->
            "drop".equals(proof.evidenceKind) || "item_pool".equals(proof.evidenceKind) || "loot_value".equals(proof.evidenceKind));
        plugin.onEvidenceFrame(first -> {
            if (!sameConsent(snapshot.session, snapshot.character, snapshot.consent, snapshot.evidenceGeneration)) return;
            if (!doubleFrame || !plugin.config.twoFrameEvidence()) {
                store.accept(first);
                return;
            }
            if (extraFrames.incrementAndGet() > 2) {
                extraFrames.decrementAndGet();
                store.accept(first);
                return;
            }
            // Independently redact the later render. It is never required for credit.
            // A bounded timeout releases the first frame if drawing stops or the second
            // frame is not safe to capture. No second upload/capture ID is created.
            var completed = new AtomicBoolean();
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500);
            java.util.function.Consumer<java.awt.image.BufferedImage> finish = second -> {
                if (!completed.compareAndSet(false, true)) return;
                extraFrames.decrementAndGet();
                if (!sameConsent(snapshot.session, snapshot.character, snapshot.consent, snapshot.evidenceGeneration)) return;
                boolean useSecond = second != null && plugin.config.twoFrameEvidence() && System.nanoTime() <= deadline;
                store.accept(useSecond ? DropEvidenceFrames.combine(first, second) : first);
            };
            var executor = plugin.executor;
            try {
                if (executor == null || executor.isShutdown()) {
                    finish.accept(null);
                    return;
                }
                executor.schedule(() -> finish.accept(null), 1500, TimeUnit.MILLISECONDS);
                executor.schedule(() -> {
                    if (completed.get()) return;
                    if (System.nanoTime() > deadline || !plugin.config.twoFrameEvidence()
                            || !sameConsent(snapshot.session, snapshot.character, snapshot.consent, snapshot.evidenceGeneration)) {
                        finish.accept(null);
                        return;
                    }
                    plugin.onEvidenceFrame(finish);
                }, 400, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException ignored) {
                finish.accept(null);
            }
        });
    }

    /** Keep the server's progress counter responsive after each game occurrence. */
    private void flushSoon() {
        var executor = plugin.executor;
        if (executor == null || executor.isShutdown() || !flushScheduled.compareAndSet(false, true)) return;
        try {
            executor.schedule(() -> {
                flushScheduled.set(false);
                if (enabled()) sync(true);
            }, EVIDENCE_FLUSH_DELAY_MS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            flushScheduled.set(false);
        }
    }
}
