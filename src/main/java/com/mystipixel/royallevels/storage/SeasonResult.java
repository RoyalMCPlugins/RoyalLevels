package com.mystipixel.royallevels.storage;

import java.util.UUID;

/**
 * One player's final place in an ended season.
 *
 * @param profileKey the profile they placed with, or empty when it is gone and any profile will do
 */
public record SeasonResult(long seasonId, String season, UUID player, String profileKey, String name, int position,
                           double xp) {
}
