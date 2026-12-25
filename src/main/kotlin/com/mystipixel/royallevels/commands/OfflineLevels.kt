package com.mystipixel.royallevels.commands

import com.mystipixel.royallevels.hooks.Boards
import com.mystipixel.royallevels.level.LevelService
import com.mystipixel.royallevels.storage.OfflineChange
import com.mystipixel.royallevels.storage.StoredLevel
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.util.concurrent.Callable

/**
 * The commands that also work on players who are offline. Their saved data cannot be changed safely then (they may be
 * on another server, or RoyalSkyblock may be about to load their profile), so a change waits in the database and is
 * carried out when they next play the profile it is for.
 */
internal object OfflineLevels {

    /**
     * Runs [online] for the online player of that name, else [offline] for what the database knows of them. Only when
     * nobody has the exact name is part of the name of an online player enough, as in other commands: otherwise
     * a change meant for an offline Bob would land on an online Bobby.
     */
    fun find(sender: CommandSender, name: String?, online: (Player) -> Unit, offline: (StoredLevel) -> Unit) {
        if (name.isNullOrBlank()) {
            sender.sendMessage(levels.langYml.getMessage("invalid-player"))
            return
        }
        Bukkit.getPlayerExact(name)?.let { return online(it) }
        val partly = { Bukkit.getPlayer(name)?.let(online) ?: sender.sendMessage(levels.langYml.getMessage("invalid-player")) }
        val store = levels.store()
        val executor = levels.dbExecutor()
        if (store == null || executor == null) {
            partly()
            return
        }
        answerLater(sender, executor.submit("find level", Callable {
            store.database().tx().inTransaction { tx -> store.find(tx, name) }
        }), slow = "lookup-slow") { found: StoredLevel?, error ->
            // they may have joined in the meantime
            val joined = Bukkit.getPlayerExact(name) ?: found?.let { Bukkit.getPlayer(it.player()) }
            when {
                joined != null -> online(joined)
                error != null -> failed(sender, error)
                found != null -> offline(found)
                else -> partly()
            }
        }
    }

    /** Saves a change for an offline player, then runs [done]. */
    fun change(sender: CommandSender, target: StoredLevel, kind: OfflineChange.Kind, amount: Double, done: () -> Unit) {
        val store = levels.store() ?: return
        val executor = levels.dbExecutor() ?: return
        answerLater(sender, executor.submit("offline change", Callable {
            store.database().tx().inTransaction { tx ->
                store.addChange(tx, target, kind, amount)
                null
            }
            if (kind == OfflineChange.Kind.RESET) {
                Boards.markChanged()
            }
            true
        })) { _, error ->
            if (error != null) {
                failed(sender, error)
            } else {
                levels.logger.info("${sender.name} changed the level of ${target.name()}, who is offline: " +
                        "${kind.name.lowercase()}${if (kind == OfflineChange.Kind.RESET) "" else " $amount"} on profile " +
                        "${target.profileKey()}.")
                done()
            }
        }
    }

    fun counted(stored: StoredLevel): StoredLevel = LevelService.counted(stored)

    private fun failed(sender: CommandSender, error: Throwable) {
        levels.logger.warning("Could not reach the level of an offline player: ${error.message}")
        sender.sendMessage(levels.langYml.getMessage("storage-error"))
    }
}
