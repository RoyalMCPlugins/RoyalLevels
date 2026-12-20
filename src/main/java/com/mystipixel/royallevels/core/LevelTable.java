package com.mystipixel.royallevels.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns total level XP into a level, and back. The cumulative cost of each level is worked out once
 * and kept, since a formula curve is an expression that is slow to evaluate.
 *
 * <p>Every loop stops at the curve's max level, at the first level that cannot be reached, and at
 * {@link #HARD_CAP}, so a broken curve can never hang the server.
 */
public final class LevelTable {

    /** No level above this is ever worked out, whatever the curve says. */
    public static final int HARD_CAP = 1_000_000;

    private final Curve curve;
    private final int maxLevel;
    // cumulative.get(l) = total XP needed to stand at level l; index 0 is 0
    private final List<Double> cumulative = new ArrayList<>();
    private boolean ended;

    public LevelTable(Curve curve) {
        this.curve = curve;
        this.maxLevel = Math.max(0, Math.min(curve.maxLevel(), HARD_CAP));
        cumulative.add(0.0);
    }

    public int maxLevel() {
        return maxLevel;
    }

    /** Total XP needed to stand at {@code level}; infinite when the level cannot be reached. */
    public synchronized double totalFor(int level) {
        if (level <= 0) {
            return 0.0;
        }
        if (!extendTo(level)) {
            return Double.POSITIVE_INFINITY;
        }
        return cumulative.get(level);
    }

    /** The cost of {@code level} alone (from the level below it). */
    public double costOf(int level) {
        if (level <= 0) {
            return 0.0;
        }
        double to = totalFor(level);
        double from = totalFor(level - 1);
        return Double.isInfinite(to) ? Double.POSITIVE_INFINITY : to - from;
    }

    /** The level that {@code totalXp} reaches. */
    public synchronized Progress progress(double totalXp) {
        double xp = Double.isFinite(totalXp) && totalXp > 0 ? totalXp : 0.0;
        // grow the table until it passes xp (kept for next time), then search it
        while (!ended && cumulative.size() - 1 < maxLevel && cumulative.get(cumulative.size() - 1) <= xp) {
            extendTo(cumulative.size());
        }
        int low = 0;
        int high = cumulative.size() - 1;
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (cumulative.get(mid) <= xp) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }
        int level = low;
        double into = xp - cumulative.get(level);
        double required = extendTo(level + 1) ? cumulative.get(level + 1) - cumulative.get(level)
                : Double.POSITIVE_INFINITY;
        return new Progress(level, into, required);
    }

    // true when cumulative.get(level) exists and is finite
    private boolean extendTo(int level) {
        if (level > maxLevel) {
            return false;
        }
        while (cumulative.size() <= level) {
            if (ended) {
                return false;
            }
            int reaching = cumulative.size();
            double cost;
            try {
                cost = curve.xpToReach(reaching);
            } catch (RuntimeException e) {
                cost = Double.NaN;
            }
            if (!Double.isFinite(cost) || cost <= 0) {
                ended = true;
                return false;
            }
            cumulative.add(cumulative.get(reaching - 1) + cost);
        }
        return true;
    }
}
