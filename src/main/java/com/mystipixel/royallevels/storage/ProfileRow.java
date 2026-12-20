package com.mystipixel.royallevels.storage;

import java.util.UUID;

/** A profile's line on the leaderboard. */
public record ProfileRow(UUID player, String profileKey, String name, boolean ironman, int level, double totalXp) {
}
