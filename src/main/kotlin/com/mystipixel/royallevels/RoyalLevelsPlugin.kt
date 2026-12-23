package com.mystipixel.royallevels

import com.mystipixel.royalcommon.storage.DbExecutor
import com.mystipixel.royalcommon.storage.MainThread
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
import com.mystipixel.royallevels.storage.Database
import com.mystipixel.royallevels.storage.Store
import com.mystipixel.royallevels.tracks.OwnerCounting
import com.mystipixel.royallevels.tracks.Tracks
import com.willfp.eco.core.command.impl.PluginCommand
import com.willfp.libreforge.loader.LibreforgePlugin
import com.willfp.libreforge.loader.configs.ConfigCategory
import org.bukkit.event.Listener
import java.sql.SQLException
import java.time.Duration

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

    init {
        plugin = this
    }

    /** The database, or null when it could not be opened (levels still work; boards and seasons do not). */
    fun store(): Store? = store

    fun dbExecutor(): DbExecutor? = executor

    // groups and rewards first: tracks and config.yml refer to them by id
    override fun loadConfigCategories(): List<ConfigCategory> = listOf(
        Groups,
        Rewards,
        Tracks
    )

    override fun handleEnable() {
        Elements.register()
        RewardLayer.register()

        try {
            val db = Database.open(dataFolder, configYml.toBukkit().getConfigurationSection("storage"), logger)
            database = db
            store = Store(db)
            executor = DbExecutor("RoyalLevels", MainThread.bukkit(this), logger)
        } catch (e: SQLException) {
            logger.severe("Could not open the database (${e.message}). Levels still work, but the " +
                    "leaderboard, seasons and the per-player record of level-up effects are off until it is fixed.")
        }

        ProfileHook.init()
        LevelPlaceholders.register()
        RoyalLevelsApi.bind(LevelService.ApiBackend)
    }

    override fun handleReload() {
        LevelSettings.reload()
        Menus.reload()
        Boards.reload()
        LevelService.onReload()
    }

    override fun createTasks() {
        LevelService.startTasks()
    }

    override fun handleDisable() {
        RoyalLevelsApi.bind(null)
        LevelService.shutdown()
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
