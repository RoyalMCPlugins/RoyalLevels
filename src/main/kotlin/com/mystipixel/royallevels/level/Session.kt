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

    /**
     * Whether [paidPlayer] came from the database. While it did not (database down or unreadable),
     * level-up effects are held back, because a new profile would otherwise pay them a second time.
     */
    var paidKnown = false

    /**
     * The highest [paidPlayer] sent to the database. A failed write sets [paidRetry] (from the database
     * thread, so no main-thread task is needed that a reload could cancel) and is sent again.
     */
    var paidSubmitted = 0
    @Volatile var paidConfirmed = 0
    @Volatile var paidRetry = false
    var paidReading = false

    var totalXp = 0.0
    var rewardLevels: Map<String, Int> = emptyMap()

    var lastEncoded: String? = null
    var rowDirty = false

    /** Removed from the coop whose profile this still is: its leaderboard row is not written any more. */
    var coopLeft = false
    var loadAttempts = 0

    val pendingReads = HashSet<String>()
    var readScheduled = false

    val ready: Boolean
        get() = data != null && profile != null
}
