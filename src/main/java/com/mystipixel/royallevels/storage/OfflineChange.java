package com.mystipixel.royallevels.storage;

/** A change staff made to the level of a player who was offline. It is carried out when they next play that profile. */
public record OfflineChange(long id, Kind kind, double amount) {

    public enum Kind {
        /** Adds {@link #amount} level XP. */
        GIVE,
        /** Sets the level to {@link #amount}. */
        SET,
        /** Starts the profile over. */
        RESET
    }
}
