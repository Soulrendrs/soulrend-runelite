package com.soulrend;

import com.soulrend.BingoApiClient.CompletionFeed;
import com.soulrend.BingoApiClient.ConfirmedTile;
import com.soulrend.BingoApiClient.EventSummary;
import com.soulrend.BingoApiClient.ProgressTile;
import com.soulrend.BingoApiClient.UnlockedTile;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Diffs the signed-in player's team board, independently of automatic evidence capture. */
final class BingoCompletionMonitor {
    static final String TITLE = "Soulrend Bingo";
    private static final int MAX_BOARDS = 5;

    private static final class Scope {
        final String session;
        final String character;

        Scope(String session, String character) {
            this.session = session;
            this.character = character;
        }
    }

    private static final class Board {
        final long participation;
        final Set<Integer> seen = new HashSet<>();
        final Set<Integer> confirmed = new HashSet<>();
        final Set<Integer> currentProgress = new HashSet<>();
        final Set<Integer> currentUnlocked = new HashSet<>();
        final Map<Integer, ProgressTile> progress = new HashMap<>();
        /** Tiles that left the feed (reset to zero); their next newer revision counts up from zero. */
        final Set<Integer> resetToZero = new HashSet<>();
        boolean progressInitialized;
        Boolean teamFinished;
        boolean finishAnnounced;
        boolean unlockInitialized;
        final Set<Integer> seenUnlocked = new HashSet<>();

        Board(long participation) {
            this.participation = participation;
        }
    }

    private final SoulrendPlugin plugin;
    private final Map<Integer, Board> boards = new HashMap<>();
    private final Map<Integer, Set<Integer>> uploadedCompletions = new HashMap<>();
    /** Ends already announced. Kept across logouts. */
    private final Set<String> announcedEnds = new HashSet<>();
    private Scope scope;

    BingoCompletionMonitor(SoulrendPlugin plugin) {
        this.plugin = plugin;
    }

    boolean enabled() {
        return plugin.config != null && (plugin.config.tilePopups() != TilePopups.OFF
                || plugin.config.boardOnScreen() || plugin.config.highlightNeededItems()
                || plugin.config.welcomeBack())
            && plugin.apiClient != null && !plugin.apiClient.needsSignIn()
            && !plugin.apiClient.isAccountPaused() && BingoApiClient.knownSite()
            && plugin.loggedIn() && !plugin.statsAreArtificial();
    }

    synchronized void clear() {
        if (scope == null) return;
        scope = null;
        boards.clear();
        uploadedCompletions.clear();
        if (plugin != null && plugin.clogBanner != null) {
            plugin.teamScreen.clear();
            plugin.clientThread.invokeLater(() -> {
                plugin.clogBanner.removeBanners(TITLE);
                if (plugin.celebration != null) plugin.celebration.clear();
            });
        }
    }

    synchronized void useScope(String session, String character) {
        String normalized = character.replace('_', ' ').strip().toLowerCase(Locale.ROOT);
        if (scope != null && session.equals(scope.session) && normalized.equals(scope.character)) return;
        clear();
        scope = new Scope(session, normalized);
    }

    synchronized List<ConfirmedTile> observe(int event, CompletionFeed feed) {
        if (feed == null || feed.completed == null) return List.of();
        if (feed.participation <= 0) {
            if (boards.remove(event) != null) forgetEvent(event);
            return List.of();
        }
        var board = boards.get(event);
        boolean baseline = board == null || board.participation != feed.participation;
        if (baseline) {
            if (board != null) forgetEvent(event);
            board = new Board(feed.participation);
            boards.put(event, board);
        }
        var added = new ArrayList<ConfirmedTile>();
        var current = new HashSet<Integer>();
        for (var tile : feed.completed) {
            if (tile != null && tile.id > 0) current.add(tile.id);
            if (tile != null && tile.id > 0 && tile.name != null && !tile.name.isBlank()
                && board.seen.add(tile.id) && !baseline
                && !uploadedCompletions.getOrDefault(event, Set.of()).contains(tile.id)) added.add(tile);
        }
        var previous = new HashSet<>(board.confirmed);
        previous.addAll(uploadedCompletions.getOrDefault(event, Set.of()));
        for (int id : previous) {
            if (!current.contains(id)) {
                // Keep historical IDs for deduplication but never show a
                // celebration for an objective that is no longer confirmed.
                board.seen.add(id);
                clearCard(event + ":" + id);
            }
        }
        board.confirmed.clear();
        board.confirmed.addAll(current);
        return added;
    }

    private void clearCard(String key) {
        if (plugin != null && plugin.clogBanner != null)
            plugin.clientThread.invokeLater(() -> plugin.clogBanner.bingoCards.clearKey(key));
    }

    synchronized boolean isConfirmed(int event, int tile) {
        var board = boards.get(event);
        return board != null && board.confirmed.contains(tile);
    }

    synchronized boolean isCurrentProgress(int event, int tile) {
        var board = boards.get(event);
        return board != null && board.currentProgress.contains(tile);
    }

    private void forgetEvent(int event) {
        uploadedCompletions.remove(event);
        if (plugin != null && plugin.clogBanner != null) {
            plugin.teamScreen.remove(event);
            plugin.clientThread.invokeLater(() -> plugin.clogBanner.bingoCards.clearEvent(event));
        }
    }

    synchronized boolean rememberUploadedNpc(int event, ConfirmedTile tile) {
        if (tile == null || !tile.self || tile.id <= 0 || tile.name == null || tile.name.isBlank()) return false;
        Board board = boards.get(event);
        if (board != null && board.seen.contains(tile.id)) return false;
        boolean added = uploadedCompletions.computeIfAbsent(event, id -> new HashSet<>()).add(tile.id);
        if (added && board != null) board.confirmed.add(tile.id);
        return added;
    }

    void announceUploadedCompletion(EventSummary event, long participation, ConfirmedTile tile, String session, String character) {
        if (!current(session, character) || !permits(true)) return;
        final Scope origin;
        synchronized (this) {
            origin = scope;
            var board = boards.get(event.id);
            if (origin == null || !session.equals(origin.session)
                || (participation > 0 && (board == null || board.participation != participation))
                || !rememberUploadedNpc(event.id, tile)) return;
        }
        plugin.clientThread.invokeLater(() -> {
            if (!current(session, character) || !Rsn.same(character, plugin.getLocalPlayerName())) return;
            synchronized (this) {
                var board = boards.get(event.id);
                if (scope != origin || (participation > 0
                    && (board == null || board.participation != participation))
                    || (board != null && !board.confirmed.contains(tile.id))
                    || !uploadedCompletions.getOrDefault(event.id, Set.of()).contains(tile.id)) return;
                show(event, tile);
            }
        });
    }

    /** Accept only a newer receipt for the current, already observed team board. */
    synchronized boolean rememberUploadedProgress(int event, long participation, ProgressTile tile) {
        var board = boards.get(event);
        if (board == null || board.participation != participation || tile == null || !tile.self
            || tile.id <= 0 || tile.revision <= 0 || tile.value <= 0 || tile.target <= 0
            || tile.name == null || tile.name.isBlank() || board.seen.contains(tile.id)
            || uploadedCompletions.getOrDefault(event, Set.of()).contains(tile.id)) return false;
        var before = board.progress.get(tile.id);
        if (before != null && tile.revision <= before.revision) return false;
        board.progress.put(tile.id, tile);
        board.currentProgress.add(tile.id);
        if (before != null && tile.value < before.value) clearCard(event + ":" + tile.id);
        return before == null || tile.value > before.value;
    }

    boolean announceUploadedProgress(EventSummary event, long participation, ProgressTile tile, String session, String character) {
        if (!current(session, character) || !permits(true)) return false;
        final Scope origin;
        synchronized (this) {
            origin = scope;
            if (origin == null || !session.equals(origin.session)
                || !rememberUploadedProgress(event.id, participation, tile)) return false;
        }
        plugin.clientThread.invokeLater(() -> {
            if (!current(session, character) || !Rsn.same(character, plugin.getLocalPlayerName())) return;
            synchronized (this) {
                var board = boards.get(event.id);
                if (scope != origin || board == null || board.participation != participation
                    || !board.currentProgress.contains(tile.id)
                    || board.progress.get(tile.id) != tile || board.seen.contains(tile.id)
                    || uploadedCompletions.getOrDefault(event.id, Set.of()).contains(tile.id)) return;
            }
            showProgress(event, tile);
        });
        return true;
    }

    synchronized List<ProgressTile> observeProgress(int event, CompletionFeed feed) {
        var board = boards.get(event);
        if (board == null || feed == null || board.participation != feed.participation) return List.of();
        var updated = new ArrayList<ProgressTile>();
        var current = new HashSet<Integer>();
        if (feed.progress != null) for (var tile : feed.progress) {
            if (tile == null || tile.id <= 0 || tile.revision <= 0 || tile.value <= 0 || tile.target <= 0
                || tile.name == null || tile.name.isBlank()) continue;
            current.add(tile.id);
            var before = board.progress.get(tile.id);
            if (before != null && (tile.revision < before.revision
                || tile.revision == before.revision && tile.value == before.value)) continue;
            board.progress.put(tile.id, tile);
            boolean fromZero = board.resetToZero.remove(tile.id) && before != null && tile.revision > before.revision;
            if (before != null && tile.value < before.value && !fromZero) clearCard(event + ":" + tile.id);
            // Corrections and equal totals must not replay progress sounds.
            if (board.progressInitialized && !board.seen.contains(tile.id)
                && (before == null || fromZero || tile.revision > before.revision && tile.value > before.value)) updated.add(tile);
        }
        for (int id : board.currentProgress) {
            if (!current.contains(id) && !board.confirmed.contains(id)) {
                clearCard(event + ":" + id);
                board.resetToZero.add(id); // issue #107
            }
        }
        board.currentProgress.clear();
        board.currentProgress.addAll(current);
        board.progressInitialized = true;
        return updated;
    }

    synchronized boolean observeTeamFinish(int event, CompletionFeed feed) {
        var board = boards.get(event);
        if (board == null || feed == null || board.participation != feed.participation
            || feed.team_finished == null) return false;
        boolean changed = !board.finishAnnounced && Boolean.FALSE.equals(board.teamFinished) && feed.team_finished;
        if (Boolean.TRUE.equals(board.teamFinished) && !feed.team_finished)
            clearCard(event + ":team-finished");
        board.teamFinished = feed.team_finished;
        if (changed) board.finishAnnounced = true;
        return changed;
    }

    synchronized List<UnlockedTile> observeUnlocks(int event, CompletionFeed feed) {
        var board = boards.get(event);
        if (board == null || feed == null || feed.completed == null
            || board.participation != feed.participation || feed.unlocked == null) return List.of();
        var added = new ArrayList<UnlockedTile>();
        var current = new HashSet<Integer>();
        for (var tile : feed.unlocked) {
            if (tile != null && tile.id > 0) current.add(tile.id);
            if (tile != null && tile.id > 0 && tile.name != null && !tile.name.isBlank()
                && board.seenUnlocked.add(tile.id) && board.unlockInitialized
                && !board.seen.contains(tile.id)) added.add(tile);
        }
        for (int id : board.currentUnlocked)
            if (!current.contains(id)) clearCard(event + ":unlock:" + id);
        board.currentUnlocked.clear();
        board.currentUnlocked.addAll(current);
        board.unlockInitialized = true;
        return added;
    }

    /** The server flags recent ends for a few minutes, so each needs announcing once. */
    synchronized boolean claimEnd(EventSummary event, String character) {
        return event != null && event.id > 0 && event.name != null && !event.name.isBlank()
            && event.characters != null && event.characters.stream().anyMatch(name -> Rsn.same(character, name))
            && announcedEnds.add(character.toLowerCase(Locale.ROOT) + ":" + event.id);
    }

    /** Starts are {@link EventStartAnnouncer}'s, for every event type. */
    void announceEnds(BingoApiClient.EventList list, String session, String character) {
        if (list.recently_ended == null) return;
        plugin.clientThread.invokeLater(() -> {
            if (!current(session, character) || !Rsn.same(character, plugin.getLocalPlayerName())
                || !plugin.config.tilePopups().team()) return;
            for (var event : list.recently_ended) {
                if (!claimEnd(event, character)) continue;
                // Not an "<event>:" key: closing the board must not take this card away.
                plugin.clogBanner.bingoCards.offer(new BingoBannerQueue.Card("schedule:" + event.id + ":ended",
                    event.name, event.team, "See the results on the website", false,
                    () -> plugin.bannerSound.playBingoCue(BannerSoundService.BingoCue.BINGO_END), 0, null, null));
                plugin.sendChatMessage(ChatPalette.Tone.DONE, event.name + " has ended.");
            }
        });
    }

    private int pollCursor;
    void poll(List<EventSummary> events, String token, String session, String character) {
        if (!current(session, character)) return;
        useScope(session, character);
        final Scope origin;
        synchronized (this) { origin = scope; }

        var active = new HashSet<Integer>();
        var eligible = new ArrayList<EventSummary>();
        for (var event : events) {
            if (event == null || event.id <= 0 || !"active".equals(event.status)
                || event.characters == null || event.characters.stream().noneMatch(name -> Rsn.same(character, name))
                || !active.add(event.id)) continue;
            eligible.add(event);
        }
        eligible.sort(java.util.Comparator.comparingInt(event -> event.id));
        int start;
        synchronized (this) {
            if (scope != origin) return;
            start = eligible.isEmpty() ? 0 : Math.floorMod(pollCursor, eligible.size());
            pollCursor = start + Math.min(MAX_BOARDS, eligible.size());
        }
        for (int offset = 0; offset < Math.min(MAX_BOARDS, eligible.size()); offset++) {
            var event = eligible.get((start + offset) % eligible.size());
            if (!current(session, character)) return;
            var feed = plugin.apiClient.bingoCompletions(event.id, token, character);
            if (!current(session, character)) return;
            final List<ConfirmedTile> additions;
            final List<ProgressTile> progress;
            final boolean teamFinished;
            final List<UnlockedTile> unlocked;
            final List<String> cheers;
            final List<ConfirmedTile> away;
            synchronized (this) {
                if (scope != origin) return;
                var before = boards.get(event.id);
                boolean arrived = before == null || feed != null && before.participation != feed.participation;
                additions = observe(event.id, feed);
                progress = observeProgress(event.id, feed);
                teamFinished = observeTeamFinish(event.id, feed);
                unlocked = observeUnlocks(event.id, feed);
                boolean usable = feed != null && feed.participation > 0 && feed.completed != null;
                cheers = usable ? plugin.teamScreen.update(event.id, event.name, feed.screen, System.currentTimeMillis()) : List.of();
                away = usable ? sinceLastVisit(event.id, feed, character, active, arrived) : List.of();
            }
            if (teamFinished || !cheers.isEmpty() || !away.isEmpty() || !additions.isEmpty() || !progress.isEmpty() || !unlocked.isEmpty()) plugin.clientThread.invokeLater(() -> {
                if (!current(session, character) || !Rsn.same(character, plugin.getLocalPlayerName())) return;
                synchronized (this) {
                    var board = boards.get(event.id);
                    if (scope != origin || board == null || feed == null || board.participation != feed.participation) return;
                    if (!away.isEmpty()) showWelcome(event, away);
                    cheers.forEach(this::showCheer);
                    for (var tile : additions)
                        if (board.confirmed.contains(tile.id)) show(event, tile);
                    for (var tile : progress) {
                        if (board.currentProgress.contains(tile.id) && board.progress.get(tile.id) == tile
                            && !board.seen.contains(tile.id)) showProgress(event, tile);
                    }
                    if (teamFinished && Boolean.TRUE.equals(board.teamFinished)) showTeamFinish(event);
                    else {
                        var stillUnlocked = new ArrayList<UnlockedTile>();
                        for (var tile : unlocked)
                            if (board.currentUnlocked.contains(tile.id) && !board.confirmed.contains(tile.id))
                                stillUnlocked.add(tile);
                        showUnlocks(event, stillUnlocked);
                    }
                }
            });
        }
        synchronized (this) {
            if (scope == origin) {
                for (Integer event : new HashSet<>(boards.keySet())) {
                    if (!active.contains(event)) {
                        boards.remove(event);
                        forgetEvent(event);
                    }
                }
                uploadedCompletions.keySet().retainAll(active);
            }
        }
    }

    /** Keeps what is finished now for the next visit; on arrival also says what teammates finished since the last one. */
    private List<ConfirmedTile> sinceLastVisit(int event, CompletionFeed feed, String character, Set<Integer> running, boolean arrived) {
        String key = WelcomeBack.key(character), saved = plugin.cfgGet(key);
        var news = arrived ? WelcomeBack.news(saved, event, feed.participation, feed.completed) : List.<ConfirmedTile>of();
        String next = WelcomeBack.remember(saved, running, event, feed.participation, boards.get(event).confirmed);
        if (!next.equals(saved)) plugin.cfgSet(key, next);
        return news;
    }

    private void showWelcome(EventSummary event, List<ConfirmedTile> away) {
        if (!plugin.config.welcomeBack()) return;
        var cue = BannerSoundService.BingoCue.WELCOME_BACK;
        var card = WelcomeBack.card(event.id, event.team, away, plugin.teamScreen.board(event.id),
            () -> plugin.bannerSound.playBingoCue(cue));
        if (!cue.wanted(plugin.config)) card.chat = null;
        plugin.clogBanner.bingoCards.offer(card);
    }

    private void showCheer(String from) {
        if (!plugin.config.welcomeBack()) return;
        plugin.celebration.cheer(from);
        plugin.sendChatMessage(ChatPalette.Tone.DONE, "gz from " + from + "!");
    }

    private void celebrate(int size, boolean own) {
        if (plugin.celebration != null) plugin.celebration.burst(size, own);
    }

    private boolean current(String session, String character) {
        return enabled() && Rsn.same(character, plugin.apiClient.getCurrentRsn())
            && session.equals(DiskFiles.fingerprint(plugin.apiClient.playerToken));
    }

    private boolean permits(boolean self) {
        return self ? plugin.config.tilePopups().mine() : plugin.config.tilePopups().team();
    }

    private void showUnlocks(EventSummary event, List<UnlockedTile> unlocked) {
        if (!plugin.config.tilePopups().team()) return;
        // Missions, secret tiles and the final tile each get their own card and sound.
        for (int stage : new int[]{UnlockedTile.FINAL, UnlockedTile.SECRET, UnlockedTile.MISSION, 0}) {
            var group = new ArrayList<UnlockedTile>();
            for (var tile : unlocked) if (tile.stage == stage) group.add(tile);
            if (!group.isEmpty()) showUnlockGroup(event, group, stage);
        }
    }

    static BannerSoundService.BingoCue unlockCue(int stage) {
        switch (stage) {
            case UnlockedTile.SECRET: return BannerSoundService.BingoCue.SECRET_UNLOCKED;
            case UnlockedTile.FINAL: return BannerSoundService.BingoCue.FINAL_UNLOCKED;
            case UnlockedTile.MISSION: return BannerSoundService.BingoCue.MISSION_UNLOCKED;
            default: return null; // ordinary tiles open quietly
        }
    }

    static String unlockWords(int stage) {
        switch (stage) {
            case UnlockedTile.SECRET: return "Secret tile unlocked: ";
            case UnlockedTile.FINAL: return "Final tile unlocked: ";
            case UnlockedTile.MISSION: return "New mission: ";
            default: return "Unlocked: ";
        }
    }

    /** "25 pts, +5 for the first team" */
    static String missionTerms(BingoApiClient.ObjectiveTiming timing) {
        if (timing == null) return "";
        var terms = new ArrayList<String>();
        if (timing.points > 0) terms.add(timing.points + (timing.points == 1 ? " pt" : " pts"));
        if (timing.exclusive) terms.add("first team only");
        else if (timing.first_bonus > 0) terms.add("+" + timing.first_bonus + " for the first team");
        return String.join(", ", terms);
    }

    /** "Ends in 2d 4h", or null when it stays open or that can't be read. */
    static String missionEnd(BingoApiClient.ObjectiveTiming timing, long now) {
        if (timing == null || timing.expires_at == null) return null;
        try {
            long minutes = (java.time.OffsetDateTime.parse(timing.expires_at).toInstant().toEpochMilli() - now) / 60_000;
            return minutes <= 0 ? null : "Ends in " + (minutes >= 1440 ? minutes / 1440 + "d " + minutes % 1440 / 60 + "h"
                : minutes >= 60 ? minutes / 60 + "h " + minutes % 60 + "m" : minutes + "m");
        } catch (java.time.format.DateTimeParseException ignored) {
            return null;
        }
    }

    private void showUnlockGroup(EventSummary event, List<UnlockedTile> unlocked, int stage) {
        var first = unlocked.get(0);
        var cue = unlockCue(stage);
        var names = new ArrayList<String>();
        for (var tile : unlocked) names.add(tile.name);
        boolean several = unlocked.size() > 1;
        String kind = stage == UnlockedTile.SECRET ? " secret tiles" : stage == UnlockedTile.MISSION ? " missions" : " tiles";
        String terms = stage == UnlockedTile.MISSION && !several ? missionTerms(first.timing) : "";
        var card = new BingoBannerQueue.Card(event.id + ":unlock:" + first.id,
            several ? unlocked.size() + kind : first.name, event.team,
            several ? "" : terms.isEmpty() ? "Now open on your board" : terms, false,
            () -> { if (cue != null) plugin.bannerSound.playBingoCue(cue); },
            first.item_id, first.icon_path, first.skill);
        card.stage = stage;
        if (stage == UnlockedTile.MISSION && !several) card.note = missionEnd(first.timing, System.currentTimeMillis());
        if (several) {
            card.names = names;
            var pictures = new ArrayList<BingoBannerQueue.Picture>();
            for (var tile : unlocked) pictures.add(new BingoBannerQueue.Picture(tile.item_id, tile.icon_path, tile.skill));
            card.pictures = pictures;
        }
        plugin.clogBanner.bingoCards.offer(card);
        plugin.sendChatMessage(ChatPalette.Tone.DONE, unlockWords(stage) + String.join(", ", names));
    }

    private void showTeamFinish(EventSummary event) {
        if (!plugin.config.tilePopups().team()) return;
        String team = event.team == null ? "Your team" : event.team;
        var card = new BingoBannerQueue.Card(event.id + ":team-finished",
            event.name, team, team + " finished every tile", true,
            () -> {
                plugin.bannerSound.playBingoCue(BannerSoundService.BingoCue.TEAM_BINGO_COMPLETE);
                celebrate(CelebrationOverlay.BOARD, true);
            },
            0, null, null);
        var board = plugin.teamScreen.board(event.id);
        if (board != null) {
            var pictures = new ArrayList<BingoBannerQueue.Picture>();
            for (var cell : board.cells)
                if (cell != null) pictures.add(new BingoBannerQueue.Picture(cell.tile.item_id, cell.tile.icon_path, cell.tile.skill));
            card.pictures = pictures;
        }
        plugin.clogBanner.bingoCards.offer(card);
        plugin.sendChatMessage(ChatPalette.Tone.DONE, team + " completed " + event.name + "!");
    }

    /** The tile's picture. The answer to an upload can lack one; the board that is already here has it. */
    private BingoBannerQueue.Picture picture(int event, int tile, int itemId, String iconPath, String skill) {
        var board = itemId > 0 || iconPath != null || skill != null ? null : plugin.teamScreen.board(event);
        if (board != null) for (var cell : board.cells)
            if (cell != null && cell.tile.id == tile)
                return new BingoBannerQueue.Picture(cell.tile.item_id, cell.tile.icon_path, cell.tile.skill);
        return new BingoBannerQueue.Picture(itemId, iconPath, skill);
    }

    /** One item is already the tile's own picture. */
    static List<BingoBannerQueue.Picture> pictures(List<Integer> items) {
        if (items == null || items.size() < 2) return List.of();
        var pictures = new ArrayList<BingoBannerQueue.Picture>();
        for (var id : items) if (id != null && id > 0) pictures.add(new BingoBannerQueue.Picture(id, null, null));
        return pictures;
    }

    /** What the team found for this tile; nothing when the tile's name already says it. Client thread. */
    private List<String> itemNames(List<Integer> items, String tile) {
        if (items == null) return List.of();
        var names = new java.util.LinkedHashSet<String>();
        for (var id : items) {
            var item = id == null || id <= 0 ? null : plugin.itemManager.getItemComposition(id);
            if (item != null && item.getName() != null && !"null".equals(item.getName())) names.add(item.getName());
        }
        return names.size() == 1 && names.iterator().next().equalsIgnoreCase(tile) ? List.of() : new ArrayList<>(names);
    }

    private void show(EventSummary event, ConfirmedTile tile) {
        if (!permits(tile.self)) return;
        var picture = picture(event.id, tile.id, tile.item_id, tile.icon_path, tile.skill);
        var card = new BingoBannerQueue.Card(event.id + ":" + tile.id, tile.name, event.team,
            "", true, () -> {
                plugin.bannerSound.playBingoCue(BannerSoundService.BingoCue.COMPLETION);
                celebrate(CelebrationOverlay.TILE, tile.self);
            },
            picture.itemId, picture.iconPath, picture.skill, false, tile.self, tile.value, tile.target,
            0, tile.contributor, tile.scope, tile.unit);
        card.pictures = pictures(tile.items);
        card.names = itemNames(tile.items, tile.name);
        plugin.clogBanner.bingoCards.offer(card);
        plugin.sendChatMessage(ChatPalette.Tone.DONE, "Tile complete: " + tile.name
            + (tile.contributor == null || tile.contributor.isBlank() ? "" : " · " + tile.contributor));
    }

    private void showProgress(EventSummary event, ProgressTile tile) {
        if (!permits(tile.self) || PopupMood.calm(plugin.config) || !tile.self && "solo".equals(tile.scope)) return;
        var progress = String.format(Locale.ROOT, "%,d / %,d%s", tile.value, tile.target,
            BingoApiClient.unitSuffix(tile.unit));
        var picture = picture(event.id, tile.id, tile.item_id, tile.icon_path, null);
        var cue = tile.self ? BannerSoundService.BingoCue.SELF_PROGRESS
            : BannerSoundService.BingoCue.TEAM_PROGRESS;
        var card = new BingoBannerQueue.Card(event.id + ":" + tile.id,
            tile.name, event.team, "", false,
            () -> plugin.bannerSound.playBingoCue(cue), picture.itemId, picture.iconPath, picture.skill,
            false, tile.self, tile.value, tile.target, tile.quantity, tile.contributor, tile.scope, tile.unit);
        card.pictures = pictures(tile.items);
        card.names = itemNames(tile.items, tile.name);
        if (cue.wanted(plugin.config)) card.chat = "Progress on " + tile.name + ": " + progress
            + (tile.contributor == null || tile.contributor.isBlank() ? "" : " · " + tile.contributor);
        plugin.clogBanner.bingoCards.offer(card);
    }
}
