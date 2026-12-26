package com.mystipixel.royallevels.storage;

import java.util.UUID;

/**
 * A profile's line on the leaderboard.
 *
 * @param offSeasonXp all the XP of the profile that no season may count (see LevelData.offSeason). What it grew by
 *                    since the last write moves the season starting point along.
 * @param ledger      names that count; under a new name it starts from 0 again
 * @param oldLevel    the level that was loaded when it was saved by a version without such a count, else -1
 */
public record ProfileRow(UUID player, String profileKey, String name, boolean ironman, int level, double totalXp,
                         double offSeasonXp, String ledger, int oldLevel) {

    public ProfileRow(UUID player, String profileKey, String name, boolean ironman, int level, double totalXp) {
        this(player, profileKey, name, ironman, level, totalXp, 0.0, "", -1);
    }
}
