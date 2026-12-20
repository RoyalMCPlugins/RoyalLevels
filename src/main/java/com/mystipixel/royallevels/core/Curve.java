package com.mystipixel.royallevels.core;

/**
 * How much level XP each level costs. Levels start at 0, so {@code xpToReach(1)} is the cost of the
 * first level, the same numbering as an EcoSkills skill.
 */
public interface Curve {

    /**
     * XP needed to go from {@code level - 1} to {@code level}. Must return a positive finite number, or
     * {@link Double#POSITIVE_INFINITY} for a level that cannot be reached.
     */
    double xpToReach(int level);

    /** The highest level, or {@link Integer#MAX_VALUE} for none. */
    int maxLevel();
}
