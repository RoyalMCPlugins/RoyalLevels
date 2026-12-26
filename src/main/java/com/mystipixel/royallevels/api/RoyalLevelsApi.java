package com.mystipixel.royallevels.api;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Static entry points for other plugins. Parameters and return values are JDK types only, so a plugin
 * with no build dependency on RoyalLevels can call them by reflection.
 *
 * <p>Values are for online players whose profile has loaded, called from the main thread. The two
 * {@code getStored...} methods also answer for offline players.
 */
public final class RoyalLevelsApi {

    /** What the plugin plugs in on enable. */
    public interface Backend {
        int level(UUID player);

        double totalXp(UUID player);

        UUID profile(UUID player);

        int trackTier(UUID player, String track);

        boolean giveLevelXp(UUID player, double amount);

        CompletableFuture<Integer> storedLevel(UUID player);

        CompletableFuture<Double> storedTotalXp(UUID player);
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

    /**
     * The RoyalSkyblock profile that {@link #getLevel} is about, also inside this plugin's events. Null without
     * RoyalSkyblock, and whenever {@link #getLevel} is -1.
     */
    public static UUID getProfile(UUID player) {
        Backend b = backend;
        return b == null || player == null ? null : b.profile(player);
    }

    /** The tier the player has reached on a track, or -1 when unknown. */
    public static int getTrackTier(UUID player, String track) {
        Backend b = backend;
        return b == null || player == null || track == null ? -1 : b.trackTier(player, track);
    }

    /**
     * The level of any player, online or not. For an offline player it is the one of the profile they last played,
     * with changes staff made since counted in. -1 when they have no level or the plugin is off; it completes
     * exceptionally when the database cannot be read.
     *
     * <p>May complete on another thread: go back to the main thread before you touch the server, and never wait for
     * it there.
     */
    public static CompletableFuture<Integer> getStoredLevel(UUID player) {
        Backend b = backend;
        return b == null || player == null ? CompletableFuture.completedFuture(-1) : b.storedLevel(player);
    }

    /** The total level XP of any player, online or not, as for {@link #getStoredLevel}. */
    public static CompletableFuture<Double> getStoredTotalXp(UUID player) {
        Backend b = backend;
        return b == null || player == null ? CompletableFuture.completedFuture(-1.0) : b.storedTotalXp(player);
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
