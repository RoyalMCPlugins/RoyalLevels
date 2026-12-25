package com.mystipixel.royallevels.storage;

/**
 * A change staff made to the level of a player who was offline. It is carried out when they next play that profile.
 *
 * @param id        random, so that it stays different from those a player already has when the database is a new one
 * @param createdAt when staff made it, in the time of the database
 */
public record OfflineChange(long id, Kind kind, double amount, long createdAt) {

    public enum Kind {
        /** Adds {@link #amount} level XP. */
        GIVE,
        /** Sets the level to {@link #amount}. */
        SET,
        /** Starts the profile over. */
        RESET
    }
}
