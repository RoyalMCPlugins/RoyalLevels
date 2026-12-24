package com.mystipixel.royallevels.hooks

import com.mystipixel.royallevels.level.LevelSettings
import com.mystipixel.royallevels.plugin
import com.mystipixel.royallevels.pretty
import com.mystipixel.royallevels.seasons.Seasons
import com.willfp.eco.core.leaderboard.Leaderboard
import com.willfp.eco.core.leaderboard.Leaderboards
import com.willfp.eco.core.leaderboard.registerStandardPlaceholders
import com.willfp.eco.core.leaderboard.registerTopPlaceholders
import com.willfp.eco.core.placeholder.PlayerlessPlaceholder
import com.willfp.eco.util.formatEco
import java.sql.SQLException
import java.util.UUID

/**
 * The leaderboards, ranked by eco's shared leaderboard service from RoyalLevels' own table:
 *
 * - level: each player's best profile, by total level XP
 * - ironman: each player's best Ironman profile
 * - season: the most level XP gained on one profile since the season started
 *
 * Refresh timing, entry caps and rank display are set in eco's config.yml under leaderboards:.
 */
object Boards {

    @Volatile
    var level: Leaderboard? = null
        private set

    @Volatile
    var ironman: Leaderboard? = null
        private set

    @Volatile
    var season: Leaderboard? = null
        private set

    fun reload() {
        Leaderboards.unregisterAll(plugin)
        level = null
        ironman = null
        season = null

        val store = plugin.store() ?: return
        if (!plugin.configYml.getBool("leaderboard.enabled")) {
            return
        }

        level = Leaderboards.register(plugin, "level") { safely { store.bestTotals(false) } }
        ironman = Leaderboards.register(plugin, "ironman") { safely { store.bestTotals(true) } }
        season = Leaderboards.register(plugin, "season") {
            safely {
                val current = store.seasonForBoard()
                if (current == null) emptyMap() else store.seasonStandings(current)
            }
        }

        val empty = plugin.langYml.getString("top.empty-position").formatEco()
        val toLevel: (Double) -> String = { xp -> LevelSettings.snapshot.table.progress(xp).level().toString() }

        // %royallevels_top_<n>_name% and %royallevels_top_<n>_level%
        level?.registerTopPlaceholders(plugin, empty, listOf("level"), toLevel)
        // %royallevels_ironman_top_<n>_name%, _value (the level), %royallevels_ironman_rank%
        ironman?.registerStandardPlaceholders(plugin, "ironman", empty, toLevel)
        // %royallevels_season_top_<n>_name%, _value (level XP gained), %royallevels_season_rank%
        season?.registerStandardPlaceholders(plugin, "season", empty) { it.pretty() }
        // %royallevels_season_name%: the season on that board
        PlayerlessPlaceholder(plugin, "season_name") { Seasons.shown()?.name() ?: "" }.register()
    }

    fun rank(uuid: UUID): Int? = level?.getPosition(uuid)

    // eco only re-reads boards on its reconcile-interval (an hour by default) because they are fed from
    // RoyalLevels' own table, not eco data, so a write here marks them and the refresh task picks it up
    @Volatile
    private var changed = false

    /** Called on the database thread after a leaderboard row was written or deleted. */
    fun markChanged() {
        changed = true
    }

    /** Refreshes the boards if a row changed since the last refresh. */
    fun refreshIfChanged() {
        if (!changed) return
        changed = false
        refreshAll()
    }

    fun refreshAll() {
        level?.refresh()
        ironman?.refresh()
        season?.refresh()
    }

    private fun safely(read: () -> Map<UUID, Double>): Map<UUID, Double> = try {
        read()
    } catch (e: SQLException) {
        plugin.logger.warning("Could not read the leaderboard: ${e.message}")
        emptyMap()
    }
}
