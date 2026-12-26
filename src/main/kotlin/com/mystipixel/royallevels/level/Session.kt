package com.mystipixel.royallevels.level

import com.mystipixel.royallevels.core.LevelData
import java.util.UUID

/**
 * Whether the leaderboard line of one loaded profile has to be written again. A new one is made on every load, so
 * a write that fails after a profile switch does not mark the next profile.
 */
class PendingRow {
    /** The last write failed (set on the database thread). */
    @Volatile
    var retry = false
}

/**
 * One online player. [data] is null while their profile is loading (join, profile switch), and while
 * it is null nothing about them is read or written.
 */
class Session(val uuid: UUID) {
    /** Bumped on every (re)load, so a load that finishes after a newer one is dropped. */
    var token = 0

    var profile: String? = null
    var ironman = false

    /** The level as it was loaded, when a version without [LevelData.ledger] had saved it, else -1. */
    var oldLevel = -1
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
    var pendingRow = PendingRow()

    /** The player level [rewardLevels] was worked out for. */
    var rewardsFor = 0

    /** The saved value that could not be read, while it blocks this profile. */
    var unreadable: String? = null

    /** Removed from the coop whose profile this still is: its leaderboard row is not written any more. */
    var coopLeft = false
    var loadAttempts = 0

    /** Changes made while the player was offline that the saved data already had in it when it was loaded. */
    var savedChanges: Set<Long> = emptySet()

    /** The last answer of [NextSteps] and when it was worked out. */
    @Volatile
    var nextSteps: Pair<Long, List<NextSteps.Step>>? = null

    /** When another thread last had it worked out again. */
    @Volatile
    var nextStepsAsked = 0L

    val pendingReads = HashSet<String>()
    var readScheduled = false

    val ready: Boolean
        get() = data != null && profile != null
}
