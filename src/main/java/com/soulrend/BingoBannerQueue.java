package com.soulrend;

import java.util.ArrayDeque;
import java.util.Deque;
import javax.swing.Icon;

/** Keeps one visible bingo alert and one latest queued update per event tile. */
final class BingoBannerQueue {
    private static final int MAX_WAITING = 8;
    static final long PROGRESS_MS = 3000;
    static final long COMPLETION_MS = 5000;

    static final class Card {
        final String key, objective, team, detail;
        final boolean completed;
        final boolean evidence;
        final boolean self;
        final Long value, target;
        final long quantity;
        final String contributor, scope, unit;
        final Runnable onShown;
        final int itemId;
        final String iconPath, skill;
        /** What an unlock card is about: UnlockedTile.SECRET, FINAL, MISSION or 0. Set before offering. */
        int stage;
        /** The small line above the heading. */
        String source = "Soulrend Bingo";
        /** Replaces the usual heading, for cards that aren't about one tile. */
        String heading;
        /** A second line under the detail, or null. */
        String note;
        /** Said in the chatbox together with the sound, or null when the news was already said. */
        String chat;
        volatile Icon icon;

        Card(String key, String objective, String team, String detail, boolean completed,
             Runnable onShown, int itemId, String iconPath, String skill) {
            this(key, objective, team, detail, completed, onShown, itemId, iconPath, skill, false);
        }

        Card(String key, String objective, String team, String detail, boolean completed,
             Runnable onShown, int itemId, String iconPath, String skill, boolean evidence) {
            this(key, objective, team, detail, completed, onShown, itemId, iconPath, skill,
                evidence, true, null, null, 0, null, null);
        }

        Card(String key, String objective, String team, String detail, boolean completed,
             Runnable onShown, int itemId, String iconPath, String skill, boolean evidence,
             boolean self, Long value, Long target, long quantity, String contributor, String scope) {
            this(key, objective, team, detail, completed, onShown, itemId, iconPath, skill,
                evidence, self, value, target, quantity, contributor, scope, null);
        }

        Card(String key, String objective, String team, String detail, boolean completed,
             Runnable onShown, int itemId, String iconPath, String skill, boolean evidence,
             boolean self, Long value, Long target, long quantity, String contributor, String scope, String unit) {
            this.unit = unit;
            this.evidence = evidence;
            this.self = self;
            this.value = value;
            this.target = target;
            this.quantity = quantity;
            this.contributor = contributor;
            this.scope = scope;
            this.key = key;
            this.objective = objective;
            this.team = team;
            this.detail = detail;
            this.completed = completed;
            this.onShown = onShown;
            this.itemId = itemId;
            this.iconPath = iconPath;
            this.skill = skill;
        }

        boolean hasProgress() { return !evidence && value != null && target != null && target > 0; }
        double fraction() { return hasProgress() ? Math.max(0, Math.min(1, value / (double) target)) : 0; }
        boolean teamFinished() { return key.endsWith(":team-finished"); }
        boolean unlocked() { return key.contains(":unlock:"); }
        boolean line() { return key.contains(":line:"); }
        boolean started() { return key.endsWith(":started"); }
        boolean ended() { return key.endsWith(":ended"); }
        /** News about the board itself, not progress on one tile. */
        boolean milestone() { return heading != null || unlocked() || line() || started() || ended(); }
        long holdMs() { return teamFinished() || heading != null ? 7000 : completed || milestone() ? COMPLETION_MS : PROGRESS_MS; }
    }

    private final Deque<Card> waiting = new ArrayDeque<>();
    private Card visible;
    private long started;
    private boolean held;
    /** Where a card's chat line goes. */
    java.util.function.Consumer<String> chatbox = line -> { };

    boolean offer(Card next) {
        if (waiting.stream().anyMatch(card -> card.key.equals(next.key)
            && (card.completed || next.evidence && !card.evidence))) return false;
        if (visible != null && visible.key.equals(next.key)) {
            if (visible.completed || next.evidence && !visible.evidence) return false;
            if (visible.evidence && !next.evidence || next.completed) {
                if (next.icon == null && visible.itemId == next.itemId
                    && java.util.Objects.equals(visible.iconPath, next.iconPath)
                    && java.util.Objects.equals(visible.skill, next.skill)) next.icon = visible.icon;
                visible = next;
                started = 0;
                waiting.removeIf(card -> card.key.equals(next.key));
                return true;
            }
            if (!next.completed) {
                if (next.icon == null && visible.itemId == next.itemId
                    && java.util.Objects.equals(visible.iconPath, next.iconPath)
                    && java.util.Objects.equals(visible.skill, next.skill)) next.icon = visible.icon;
                visible = next;
                return true;
            }
        }
        waiting.removeIf(card -> card.key.equals(next.key));
        if (waiting.size() >= MAX_WAITING) {
            var partial = waiting.stream().filter(card -> !card.completed).findFirst().orElse(null);
            if (partial == null && !next.completed) return false;
            if (partial != null) waiting.remove(partial);
        }
        waiting.addLast(next);
        // A confirmed win should not sit behind an ordinary progress card.
        // Keep existing celebrations and unlocks intact; audio remains serialized.
        if (next.completed && visible != null && !visible.completed && !visible.milestone()) {
            visible = null;
            started = 0;
        }
        return true;
    }

    Card current(long now) { return current(now, false); }

    /** While {@code hold}, the card on screen finishes but no new one starts. What waited then comes together. */
    Card current(long now, boolean hold) {
        if (hold) {
            if (!waiting.isEmpty()) held = true;
            if (visible != null && started != 0 && now - started < visible.holdMs()) return visible;
            visible = null;
            started = 0;
            return null;
        }
        if (held) {
            held = false;
            gather();
        }
        if (visible == null || started != 0 && now - started >= visible.holdMs()) {
            visible = waiting.stream().filter(Card::teamFinished).findFirst().orElse(null);
            if (visible == null) visible = waiting.stream().filter(card -> card.completed).findFirst().orElse(null);
            if (visible == null) visible = waiting.stream().filter(Card::milestone).findFirst().orElse(null);
            if (visible == null) visible = waiting.pollFirst();
            else waiting.remove(visible);
            started = 0;
        }
        if (visible != null && started == 0) {
            started = now;
            visible.onShown.run();
            if (visible.chat != null) chatbox.accept(visible.chat);
        }
        return visible;
    }

    /** Ordinary tile news that waited becomes one card. The whole board, starts and ends keep their own. */
    private void gather() {
        var news = new java.util.ArrayList<Card>();
        for (var card : waiting)
            if (!card.teamFinished() && card.heading == null && !card.started() && !card.ended()
                && (card.completed || card.milestone() || card.hasProgress())) news.add(card);
        if (news.size() < 2) return;
        int tiles = 0, lines = 0, opened = 0, moved = 0;
        Card best = null;
        for (var card : news) {
            if (card.completed) tiles++;
            else if (card.line()) lines++;
            else if (card.unlocked()) opened++;
            else moved++;
            if (best == null || rank(card) > rank(best)) best = card;
        }
        var parts = new java.util.StringJoiner(", ");
        if (tiles > 0) parts.add(count(tiles, "tile") + " finished");
        if (lines > 0) parts.add(count(lines, "line") + " complete");
        if (opened > 0) parts.add(count(opened, "new tile"));
        if (moved > 0) parts.add(count(moved, "tile") + " closer");
        waiting.removeAll(news);
        var together = new Card("while-fighting", parts.toString(), best.team,
            best.objective + " +" + (news.size() - 1) + " more", tiles > 0, best.onShown,
            best.itemId, best.iconPath, best.skill);
        together.heading = "While you were fighting";
        together.icon = best.icon;
        together.chat = "While you were fighting: " + parts + ".";
        waiting.addFirst(together);
    }

    private static int rank(Card card) { return card.line() ? 3 : card.completed ? 2 : card.unlocked() ? 1 : 0; }

    private static String count(int n, String what) { return n + " " + what + (n == 1 ? "" : "s"); }

    long elapsed(long now) {
        return Math.max(0, now - started);
    }

    void clearKey(String key) {
        waiting.removeIf(card -> card.key.equals(key) && !card.evidence);
        if (visible != null && visible.key.equals(key) && !visible.evidence) {
            visible = null;
            started = 0;
        }
    }

    void clearEvent(int event) {
        String prefix = event + ":";
        waiting.removeIf(card -> card.key.startsWith(prefix));
        if (visible != null && visible.key.startsWith(prefix)) {
            visible = null;
            started = 0;
        }
    }

    void clear() {
        visible = null;
        waiting.clear();
        started = 0;
        held = false;
    }
}
