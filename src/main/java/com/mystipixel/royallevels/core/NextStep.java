package com.mystipixel.royallevels.core;

import java.util.Comparator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How close a player is to the next tier of a track.
 *
 * @param done    how much of the way from the last tier to the next one is behind them, from 0 up to 1
 * @param tier    the tier they are working on
 * @param maxTier the last tier of the track
 */
public record NextStep(String track, double done, int tier, int maxTier) {

    /** The closest first. Where nothing is known to be done yet, the track that is less far along is the easier one. */
    public static final Comparator<NextStep> CLOSEST = Comparator.comparingDouble(NextStep::done).reversed()
            .thenComparingDouble(step -> (double) step.tier() / step.maxTier())
            .thenComparing(NextStep::track);

    private static final Pattern LEVELLED = Pattern.compile("%(ecoskills|ecojobs|ecopets)_([a-z0-9_]+?)(?:_level)?%");
    private static final Pattern COLLECTION = Pattern.compile("%ecocollections_([a-z0-9_]+)%");

    /**
     * The next step on a ladder, or null when every tier is reached.
     *
     * @param value    the highest value reached
     * @param progress how far the value is toward going up by one, from 0 up to 1
     */
    public static NextStep of(String track, TierLadder ladder, double value, double progress) {
        int tier = ladder.tierFor(value);
        if (tier >= ladder.maxTier()) {
            return null;
        }
        double from = ladder.requirement(tier);
        double done = (value + progress - from) / (ladder.requirement(tier + 1) - from);
        return new NextStep(track, Math.clamp(done, 0.0, 0.999), tier + 1, ladder.maxTier());
    }

    /**
     * A level only shows whole numbers, so by itself it gives no idea of how close the next one is. For a track that
     * reads just the level of an EcoSkills skill, EcoJobs job, EcoPets pet or EcoCollections collection, this is the
     * placeholder of the same plugin that tells; null for anything else.
     */
    public static String progressPlaceholder(String value) {
        Matcher levelled = LEVELLED.matcher(value.trim());
        if (levelled.matches()) {
            return "%" + levelled.group(1) + "_" + levelled.group(2) + "_percentage_progress%";
        }
        Matcher collection = COLLECTION.matcher(value.trim());
        return collection.matches() ? "%ecocollections_" + collection.group(1) + "_percent%" : null;
    }
}
