package com.mystipixel.royallevels.core;

/**
 * Where a total amount of level XP puts a player.
 *
 * @param level    the level reached
 * @param current  XP banked toward the next level
 * @param required XP the next level costs, infinite at the top
 */
public record Progress(int level, double current, double required) {

    public boolean atMax() {
        return Double.isInfinite(required);
    }

    /** 0..1, never NaN. At the top it reads as full. */
    public double fraction() {
        if (atMax() || required <= 0) {
            return 1.0;
        }
        return Math.max(0.0, Math.min(1.0, current / required));
    }
}
