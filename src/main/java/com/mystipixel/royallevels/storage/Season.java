package com.mystipixel.royallevels.storage;

/** A season of the season leaderboard. {@code endedAt} is null while it runs. */
public record Season(long id, String name, long startedAt, Long endedAt) {

    public boolean active() {
        return endedAt == null;
    }
}
