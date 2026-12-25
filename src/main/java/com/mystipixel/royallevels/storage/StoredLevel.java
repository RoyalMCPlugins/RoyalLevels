package com.mystipixel.royallevels.storage;

import com.mystipixel.royallevels.core.LevelTable;

import java.util.List;
import java.util.UUID;

/**
 * The level of a player on the profile they last played, as the database knows it.
 *
 * @param level   the level when it was last saved, without {@code waiting}
 * @param totalXp the total level XP when it was last saved, without {@code waiting}
 * @param waiting changes made since that are not carried out yet, oldest first
 */
public record StoredLevel(UUID player, String name, String profileKey, int level, double totalXp,
                          List<OfflineChange> waiting) {

    /** The level and XP with the waiting changes counted in; none are left waiting in what this returns. */
    public StoredLevel withWaiting(LevelTable table, boolean keepLevel) {
        int newLevel = level;
        double xp = totalXp;
        for (OfflineChange change : waiting) {
            switch (change.kind()) {
                case GIVE -> {
                    xp += change.amount();
                    int reached = table.progress(xp).level();
                    newLevel = keepLevel ? Math.max(newLevel, reached) : reached;
                }
                case SET -> {
                    newLevel = (int) Math.clamp((long) change.amount(), 0, table.maxLevel());
                    xp = table.totalFor(newLevel);
                }
                case RESET -> {
                    newLevel = 0;
                    xp = 0;
                }
            }
        }
        return new StoredLevel(player, name, profileKey, newLevel, xp, List.of());
    }
}
