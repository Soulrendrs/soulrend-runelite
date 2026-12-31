package com.soulrend;

import com.soulrend.overhaul.EventType;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import javax.swing.Icon;

/** Keeps one visible bingo alert and one latest queued update per event tile. */
final class BingoBannerQueue {
    private static final int MAX_WAITING = 8;
    static final long PROGRESS_MS = 3000;
    static final long COMPLETION_MS = 5000;

    /** A small picture on a card, loaded once the card is shown. */
    static final class Picture {
        final int itemId;
        final String iconPath, skill;
        volatile Icon icon;

        Picture(int itemId, String iconPath, String skill) {
            this.itemId = itemId;
            this.iconPath = iconPath;
            this.skill = skill;
        }
    }

    static final class Badge {
        enum Kind { POINTS, FIRST_TEAM, TIME, LAST_HOURS, CHEAPER }
        final Kind kind;
        final String text;

        Badge(Kind kind, String text) {
            this.kind = kind;
            this.text = text;
        }
    }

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
        /** Named above the heading, and pictured when the card has no picture of its own; null is Soulrend itself. */
        EventType about = EventType.CLASSIC_BINGO;
        /** Something is wrong: a red card without the festive rays. */
        boolean warning;
        /** Replaces the usual heading, for cards that aren't about one tile. */
        String heading;
        /** Said in the chatbox together with the sound, or null when the news was already said. */
        String chat;
        /** Names of what the card is about, when there are several: as many as fit, then "+N more". */
        List<String> names = List.of();
        /** Items that counted, or the tiles of a finished board. */
        List<Picture> pictures = List.of();
        /** Short facts with their own little picture, under the title. */
        List<Badge> badges = List.of();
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

        /** The small line above the heading, the same for every card of an event type. */
        String source() {
            return about == null ? "Soulrend" : about == EventType.CLASSIC_BINGO ? "Soulrend Bingo" : "Soulrend " + about.label;
        }
        boolean hasProgress() { return !evidence && value != null && target != null && target > 0; }
        double fraction() { return hasProgress() ? Math.max(0, Math.min(1, value / (double) target)) : 0; }
        boolean teamFinished() { return key.endsWith(":team-finished"); }
        boolean unlocked() { return key.contains(":unlock:"); }
        boolean started() { return key.endsWith(":started"); }
        boolean ended() { return key.endsWith(":ended"); }
        /** News about the board itself, not progress on one tile. */
        boolean milestone() { return !warning && (heading != null || unlocked() || started() || ended()); }
        long holdMs() { return teamFinished() || heading != null ? 7000 : completed || milestone() ? COMPLETION_MS : PROGRESS_MS; }
    }

    private final Deque<Card> waiting = new ArrayDeque<>();
    private Card visible;
    private long started;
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

    Card current(long now) {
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
    }
}
