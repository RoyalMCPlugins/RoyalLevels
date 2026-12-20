package com.mystipixel.royallevels.level

import com.mystipixel.royallevels.core.LevelData
import java.util.UUID

/**
 * One online player. [data] is null while their profile is loading (join, profile switch), and while
 * it is null nothing about them is read or written.
 */
class Session(val uuid: UUID) {
    /** Bumped on every (re)load, so a load that finishes after a newer one is dropped. */
    var token = 0

    var profile: String? = null
    var ironman = false
    var data: LevelData? = null

    /** The per-player record of paid level-up effects (level-up-effects-per-player). */
    var paidPlayer = 0

    var totalXp = 0.0
    var rewardLevels: Map<String, Int> = emptyMap()

    var lastEncoded: String? = null
    var rowDirty = false
    var loadAttempts = 0

    val pendingReads = HashSet<String>()
    var readScheduled = false

    val ready: Boolean
        get() = data != null && profile != null
}
