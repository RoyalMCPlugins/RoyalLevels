package com.mystipixel.royallevels.core;

import java.util.List;

/** Works out which season of the calendar in config.yml has to start or end. Times are epoch milliseconds. */
public final class SeasonCalendar {

    /** A planned season. {@code end} is null when it runs until the next one starts or an admin ends it. */
    public record Entry(String name, long start, Long end) {
    }

    /** A season that was started, by the calendar or by an admin. */
    public record Started(String name, long startedAt, Long endedAt) {

        public boolean active() {
            return endedAt == null;
        }
    }

    /** What to do now. Starting a season ends the running one, so only one of the two is ever set. */
    public record Action(Entry start, boolean end) {
        public static final Action NOTHING = new Action(null, false);
    }

    private SeasonCalendar() {
    }

    /**
     * A planned season starts once: when an admin ends it early, it stays ended. One that is already over when
     * the server comes back up is not started. The season an admin started by hand gives way to a planned one
     * whose start comes later.
     */
    public static Action decide(List<Entry> entries, List<Started> seasons, long now) {
        Started active = seasons.stream().filter(Started::active).findFirst().orElse(null);
        Entry due = null;
        for (Entry entry : entries) {
            if (entry.start() > now || (entry.end() != null && entry.end() <= now)) {
                continue;
            }
            if (due == null || entry.start() > due.start()) {
                due = entry;
            }
        }
        if (due != null) {
            Entry entry = due;
            boolean done = seasons.stream().anyMatch(s -> s.name().equalsIgnoreCase(entry.name())
                    && (s.active() || s.endedAt() > entry.start()));
            if (!done && (active == null || active.startedAt() < entry.start())) {
                return new Action(entry, false);
            }
        }
        if (active != null) {
            for (Entry entry : entries) {
                if (entry.end() != null && entry.end() <= now && active.startedAt() < entry.end()
                        && active.name().equalsIgnoreCase(entry.name())) {
                    return new Action(null, true);
                }
            }
        }
        return Action.NOTHING;
    }
}
