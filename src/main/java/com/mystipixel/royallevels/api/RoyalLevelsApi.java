package com.mystipixel.royallevels.api;

import java.util.UUID;

/**
 * Static entry points for other plugins. Parameters and return values are JDK types only, so a plugin
 * with no build dependency on RoyalLevels can call them by reflection.
 *
 * <p>Values are for online players whose profile has loaded. Call from the main thread.
 */
public final class RoyalLevelsApi {

    /** What the plugin plugs in on enable. */
    public interface Backend {
        int level(UUID player);

        double totalXp(UUID player);

        int trackTier(UUID player, String track);

        boolean giveLevelXp(UUID player, double amount);
    }

    private static volatile Backend backend;

    private RoyalLevelsApi() {
    }

    public static void bind(Backend value) {
        backend = value;
    }

    /** The player's level, or -1 when they are offline, their profile has not loaded, or the plugin is off. */
    public static int getLevel(UUID player) {
        Backend b = backend;
        return b == null || player == null ? -1 : b.level(player);
    }

    /** The player's total level XP, or -1 as for {@link #getLevel}. */
    public static double getTotalXp(UUID player) {
        Backend b = backend;
        return b == null || player == null ? -1 : b.totalXp(player);
    }

    /** The tier the player has reached on a track, or -1 when unknown. */
    public static int getTrackTier(UUID player, String track) {
        Backend b = backend;
        return b == null || player == null || track == null ? -1 : b.trackTier(player, track);
    }

    /**
     * Gives bonus level XP, the same as the {@code give_level_xp} effect: it fires the cancellable XP
     * event and counts {@code level_xp_multiplier}. Returns false when nothing was given.
     */
    public static boolean giveLevelXp(UUID player, double amount) {
        Backend b = backend;
        return b != null && player != null && b.giveLevelXp(player, amount);
    }
}
