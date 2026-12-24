package com.mystipixel.royallevels.storage;

import java.util.UUID;

/**
 * A profile's line on the leaderboard.
 *
 * @param offSeasonXp the part of the XP change since the last write that is not progress made now: old progress
 *                    counted late, config changes and admin corrections. It moves the season starting point along.
 */
public record ProfileRow(UUID player, String profileKey, String name, boolean ironman, int level, double totalXp,
                         double offSeasonXp) {

    public ProfileRow(UUID player, String profileKey, String name, boolean ironman, int level, double totalXp) {
        this(player, profileKey, name, ironman, level, totalXp, 0.0);
    }
}
