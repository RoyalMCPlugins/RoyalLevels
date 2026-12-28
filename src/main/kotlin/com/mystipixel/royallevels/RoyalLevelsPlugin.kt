package com.mystipixel.royallevels

import com.mystipixel.royalcommon.config.Yaml
import com.mystipixel.royalcommon.storage.DbExecutor
import com.mystipixel.royalcommon.storage.MainThread
import com.mystipixel.royalcommon.util.Startup
import com.mystipixel.royallevels.api.RoyalLevelsApi
import com.mystipixel.royallevels.commands.CommandLevel
import com.mystipixel.royallevels.commands.CommandRoyalLevels
import com.mystipixel.royallevels.groups.Groups
import com.mystipixel.royallevels.gui.Menus
import com.mystipixel.royallevels.hooks.Boards
import com.mystipixel.royallevels.hooks.ProfileHook
import com.mystipixel.royallevels.level.LevelPlaceholders
import com.mystipixel.royallevels.level.LevelService
import com.mystipixel.royallevels.level.LevelSettings
import com.mystipixel.royallevels.libreforge.Elements
import com.mystipixel.royallevels.rewards.RewardLayer
import com.mystipixel.royallevels.rewards.Rewards
import com.mystipixel.royallevels.seasons.Seasons
import com.mystipixel.royallevels.storage.Database
import com.mystipixel.royallevels.storage.Store
import com.mystipixel.royallevels.tracks.OwnerCounting
import com.mystipixel.royallevels.tracks.Tracks
import com.willfp.eco.core.command.impl.PluginCommand
import com.willfp.eco.core.config.base.ConfigYml
import com.willfp.libreforge.loader.LibreforgePlugin
import com.willfp.libreforge.loader.configs.ConfigCategory
import org.bukkit.event.Listener
import java.sql.SQLException
import java.time.Duration
import java.util.logging.Level

lateinit var plugin: RoyalLevelsPlugin
    internal set

/**
 * RoyalLevels entry point. One overall level per player (per RoyalSkyblock profile), worked out from
 * tracks: numbers the plugin watches, each paying level XP once per tier. The maths and storage are
 * plain Java in core/ and storage/; this package is the eco and libreforge glue.
 */
class RoyalLevelsPlugin : LibreforgePlugin() {

    private var database: Database? = null
    private var executor: DbExecutor? = null
    private var store: Store? = null

    /** How many parts of the last reload failed; the console says which. */
    var reloadProblems = 0
        internal set

    // config.yml was broken at startup and the plugin was disabled; eco still finishes its own enable steps
    private var stopped = false

    private class BadConfigException(message: String) : Exception(message)

    init {
        plugin = this
    }

    /** The database, or null when it could not be opened (levels still work; boards and seasons do not). */
    fun store(): Store? = store

    fun dbExecutor(): DbExecutor? = executor

    /**
     * Keep keys the shipped config.yml doesn't have. eco's default drops every such key at startup, and
     * several sections here are open lists the owner fills in (prefixes, reward-messages, placeholders) or
     * settings that ship commented out (max-level, xp-requirements). Missing default keys are still added.
     */
    override fun createConfigYml(): ConfigYml = ConfigYml(this, false)

    // groups and rewards first: tracks and config.yml refer to them by id
    override fun loadConfigCategories(): List<ConfigCategory> = listOf(
        Groups,
        Rewards,
        Tracks
    )

    override fun handleEnable() {
        // A config.yml that is not valid YAML reads as empty. Running on that would use the default curve and
        // SQLite, and levels raised by the wrong curve stay raised, so stop before anything is registered.
        Yaml.problem(dataFolder.resolve("config.yml"), "config.yml")?.let { problem ->
            stopped = true
            Startup.fail(this, "Could not start", BadConfigException(problem))
            return
        }

        Elements.register()
        RewardLayer.register()

        try {
            val db = Database.openConfigured(dataFolder, logger)
            database = db
            store = Store(db) { ProfileHook.isPerPlayer }
            executor = DbExecutor("RoyalLevels", MainThread.bukkit(this), logger)
        } catch (e: SQLException) {
            logger.severe("Could not open the database (${e.message}). Levels still work, but the leaderboard " +
                    "and seasons are off, and level-up effects are held back (not lost) while " +
                    "level-up-effects-per-player is on. Fix the database and restart to pay them.")
        }

        // whatever happened to the database: until this has run nobody has a level
        ProfileHook.init(store)
        LevelPlaceholders.register()
        RoyalLevelsApi.bind(LevelService.ApiBackend)
    }

    override fun handleReload() {
        if (stopped) return
        reloadProblems = 0
        // each step on its own: a mistake in a menu must not leave online players unread
        step("config.yml") { LevelSettings.reload() }
        step("the menus") { Menus.reload() }
        step("the leaderboards") { Boards.reload() }
        step("the seasons") { Seasons.reload() }
        step("online players") { LevelService.onReload() }
    }

    private fun step(what: String, run: () -> Unit) {
        try {
            run()
        } catch (e: Exception) {
            reloadProblems++
            logger.log(Level.SEVERE, "Could not reload $what", e)
        }
    }

    override fun createTasks() {
        if (stopped) return
        LevelService.startTasks()
        Seasons.startTasks()
    }

    override fun handleDisable() {
        RoyalLevelsApi.bind(null)
        LevelService.shutdown()
        Seasons.shutdown()
        ProfileHook.stop()
        executor?.let {
            val report = it.shutdown(Duration.ofSeconds(10))
            if (!report.drained()) {
                logger.warning("Database work left at shutdown: ${report.leftOver()}")
            }
        }
        database?.close()
    }

    override fun loadPluginCommands(): List<PluginCommand> = listOf(
        CommandLevel,
        CommandRoyalLevels
    )

    // the libreforge elements register their own listeners; OwnerCounting counts triggers dispatched on minions
    override fun loadListeners(): List<Listener> = listOf(
        LevelService,
        OwnerCounting
    )
}
