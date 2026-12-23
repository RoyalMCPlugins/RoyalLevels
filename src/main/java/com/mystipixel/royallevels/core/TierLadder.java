package com.mystipixel.royallevels.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * The tiers of one track: the value each tier needs and the level XP each tier pays. A track's level
 * XP is always worked out from the highest value reached, so it can be recomputed at any time and never
 * pays a tier twice.
 */
public final class TierLadder {

    private final double[] requirements; // requirements[i] = value needed for tier i + 1
    private final double[] cumulativeXp; // cumulativeXp[t] = XP paid for tiers 1..t

    /**
     * @param requirements the value each tier needs, already cut with {@link #reachable}
     * @param tierXp       the XP each tier pays; missing entries pay 0, extra entries are ignored
     */
    public TierLadder(List<Double> requirements, List<Double> tierXp) {
        this.requirements = requirements.stream().mapToDouble(Double::doubleValue).toArray();
        this.cumulativeXp = new double[this.requirements.length + 1];
        for (int tier = 1; tier <= this.requirements.length; tier++) {
            double xp = tier - 1 < tierXp.size() ? tierXp.get(tier - 1) : 0.0;
            if (!Double.isFinite(xp) || xp < 0) {
                xp = 0.0;
            }
            cumulativeXp[tier] = cumulativeXp[tier - 1] + xp;
        }
    }

    /**
     * The requirements up to the first one that is not strictly above the one before it (or not above 0
     * for tier 1). Such a tier could never be reached. {@code warn} is told which tier stopped the list.
     */
    public static List<Double> reachable(List<Double> configured, Consumer<String> warn) {
        List<Double> out = new ArrayList<>();
        double previous = 0.0;
        for (int i = 0; i < configured.size(); i++) {
            double requirement = configured.get(i);
            if (!Double.isFinite(requirement) || requirement <= previous) {
                warn.accept("the requirement for tier " + (i + 1) + " is " + requirement + ", which is not greater than "
                        + (i == 0 ? "0" : "the previous tier") + "; tiers " + (i + 1) + " to " + configured.size()
                        + " are ignored");
                break;
            }
            out.add(requirement);
            previous = requirement;
        }
        return out;
    }

    public int maxTier() {
        return requirements.length;
    }

    /** The tier a value reaches. */
    public int tierFor(double value) {
        if (!Double.isFinite(value)) {
            return 0;
        }
        int index = Arrays.binarySearch(requirements, value);
        // found: tiers up to and including it; not found: insertion point = tiers below it
        return index >= 0 ? index + 1 : -index - 1;
    }

    /** The value tier {@code tier} needs; 0 for tier 0, infinite past the top. */
    public double requirement(int tier) {
        if (tier <= 0) {
            return 0.0;
        }
        return tier <= requirements.length ? requirements[tier - 1] : Double.POSITIVE_INFINITY;
    }

    /** Level XP for reaching tiers 1..tier. */
    public double xpAt(int tier) {
        int clamped = Math.max(0, Math.min(tier, requirements.length));
        return cumulativeXp[clamped];
    }

    /** Level XP tier {@code tier} pays on its own. */
    public double xpOf(int tier) {
        if (tier <= 0 || tier > requirements.length) {
            return 0.0;
        }
        return cumulativeXp[tier] - cumulativeXp[tier - 1];
    }

    /** Level XP a track pays when complete. */
    public double totalXp() {
        return cumulativeXp[requirements.length];
    }
}
