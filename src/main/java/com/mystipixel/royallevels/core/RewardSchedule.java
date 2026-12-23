package com.mystipixel.royallevels.core;

import java.util.List;

/**
 * One entry of {@code rewards:} in config.yml: which reward, how many reward levels per level, and on
 * which levels. The same rules as an EcoSkills skill's rewards. The reward level is always worked out
 * from the player's current level, so a changed file is right for everyone on reload.
 *
 * @param reward     the reward id
 * @param levels     reward levels given on each matching level
 * @param startLevel first matching level, or null
 * @param endLevel   last matching level, or null
 * @param every      only every n-th level, or null
 * @param levelList  only these levels, or null
 */
public record RewardSchedule(String reward, int levels, Integer startLevel, Integer endLevel, Integer every,
                             List<Integer> levelList) {

    /** Whether level {@code level} gives this reward. */
    public boolean matches(int level) {
        if (level < 1) {
            return false;
        }
        if (startLevel != null && level < startLevel) {
            return false;
        }
        if (endLevel != null && level > endLevel) {
            return false;
        }
        if (every != null && every > 0) {
            if (endLevel != null) {
                int start = startLevel != null ? startLevel : 1;
                int num = level - start + 1;
                if (num % every != 0) {
                    return false;
                }
            } else {
                int start = startLevel != null ? startLevel : 0;
                if ((level - start) % every != 0) {
                    return false;
                }
            }
        }
        return levelList == null || levelList.contains(level);
    }

    /** Reward levels earned from level 1 to {@code level}. */
    public int cumulative(int level) {
        int sum = 0;
        for (int l = 1; l <= level; l++) {
            if (matches(l)) {
                sum += levels;
            }
        }
        return sum;
    }
}
