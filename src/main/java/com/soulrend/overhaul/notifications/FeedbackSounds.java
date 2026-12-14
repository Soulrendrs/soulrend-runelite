package com.soulrend.overhaul.notifications;

import java.util.EnumSet;
import java.util.Objects;

/** Policy only. Coordinator wires the existing single playback service; no audio assets or threads. */
public final class FeedbackSounds {
    public enum Cue { OBJECTIVE_COMPLETE, EVENT_START, PERSONAL_BEST, COMPETITION_COMPLETE, MAJOR_ACHIEVEMENT }
    private FeedbackSounds() {}

    public static Cue select(EventActivity a, boolean muted, boolean reducedDistraction,
                             boolean assetsCleared, int volume, EnumSet<Cue> enabled) {
        Objects.requireNonNull(a);
        if (a.status != EventActivity.Status.CONFIRMED) return null;
        Cue cue;
        switch (a.kind) {
            case OBJECTIVE_COMPLETED: cue = Cue.OBJECTIVE_COMPLETE; break;
            case EVENT_STARTED: cue = Cue.EVENT_START; break;
            case PERSONAL_BEST: cue = Cue.PERSONAL_BEST; break;
            case FINAL_RESULTS: case EVENT_COMPLETED: cue = Cue.COMPETITION_COMPLETE; break;
            case TEAM_MILESTONE: case RESULT_VERIFIED: cue = Cue.MAJOR_ACHIEVEMENT; break;
            default: return null;
        }
        return allowed(cue, muted, reducedDistraction, assetsCleared, volume)
                && enabled != null && enabled.contains(cue) ? cue : null;
    }

    /** Explicit preview ignores category toggle, not mute, distraction or licensing gates. */
    public static boolean allowed(Cue cue, boolean muted, boolean reducedDistraction,
                                  boolean assetsCleared, int volume) {
        return cue != null && !muted && !reducedDistraction && assetsCleared && volume > 0 && volume <= 100;
    }
}
