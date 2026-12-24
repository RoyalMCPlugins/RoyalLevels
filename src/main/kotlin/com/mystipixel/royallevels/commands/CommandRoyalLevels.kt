package com.mystipixel.royallevels.commands

import com.mystipixel.royallevels.hooks.Boards
import com.mystipixel.royallevels.level.LevelService
import com.mystipixel.royallevels.plugin
import com.mystipixel.royallevels.pretty
import com.mystipixel.royallevels.rewards.Rewards
import com.mystipixel.royallevels.storage.Season
import com.mystipixel.royallevels.tracks.Tracks
import com.willfp.eco.core.command.impl.PluginCommand
import com.willfp.eco.core.command.impl.Subcommand
import com.willfp.eco.util.StringUtils
import com.willfp.eco.util.formatEco
import com.willfp.eco.util.toNiceString
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.util.StringUtil
import java.text.SimpleDateFormat
import java.util.Date
import java.util.concurrent.Callable
import java.util.concurrent.TimeUnit

private val levels get() = plugin

/** /royallevels: admin commands. */
object CommandRoyalLevels : PluginCommand(
    plugin,
    "royallevels",
    "royallevels.command.royallevels",
    false
) {
    init {
        addSubcommand(Reload)
            .addSubcommand(Give)
            .addSubcommand(SetLevel)
            .addSubcommand(SetTrack)
            .addSubcommand(GiveTrack)
            .addSubcommand(Recalc)
            .addSubcommand(Reset)
            .addSubcommand(SeasonCommand)
    }

    override fun onExecute(sender: CommandSender, args: List<String>) {
        sender.sendMessage(plugin.langYml.getMessage("invalid-command"))
    }

    override fun getAliases(): List<String> = listOf("rlevels")

    private fun message(key: String, vararg replacements: Pair<String, String>): String {
        var out = plugin.langYml.getMessage(key, StringUtils.FormatOption.WITHOUT_PLACEHOLDERS)
        for ((from, to) in replacements) {
            out = out.replace(from, to)
        }
        return out.formatEco()
    }

    private fun players(arg: String): List<String> =
        StringUtil.copyPartialMatches(arg, Bukkit.getOnlinePlayers().map { it.name }, mutableListOf())

    /** The player, if their level has loaded; otherwise tells the sender and returns null. */
    private fun loaded(sender: CommandSender, player: Player): Player? {
        if (LevelService.isLoaded(player)) {
            return player
        }
        sender.sendMessage(message("not-loaded", "%player%" to player.name))
        return null
    }

    object Reload : Subcommand(plugin, "reload", "royallevels.command.reload", false) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            val time = plugin.reloadWithTime()
            sender.sendMessage(message("reloaded",
                "%time%" to time.toNiceString(),
                "%tracks%" to Tracks.values().size.toString(),
                "%rewards%" to Rewards.values().size.toString()))
            if (levels.reloadProblems > 0) {
                sender.sendMessage(message("reload-problems"))
            }
        }
    }

    object Give : Subcommand(plugin, "give", "royallevels.command.give", false) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            val player = loaded(sender, notifyPlayerRequired(args.getOrNull(0), "invalid-player")) ?: return
            val amount = notifyNull(args.getOrNull(1)?.toDoubleOrNull()?.takeIf { it > 0 && it.isFinite() }, "invalid-amount")
            // admin XP is exact: no multipliers, no disabled-world check
            if (!LevelService.giveLevelXp(player, amount, multiply = false)) {
                sender.sendMessage(message("invalid-amount"))
                return
            }
            sender.sendMessage(message("gave-level-xp", "%player%" to player.name, "%amount%" to amount.pretty()))
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> = when (args.size) {
            1 -> players(args[0])
            2 -> StringUtil.copyPartialMatches(args[1], listOf("10", "100", "1000"), mutableListOf())
            else -> emptyList()
        }
    }

    object SetLevel : Subcommand(plugin, "set", "royallevels.command.set", false) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            val player = loaded(sender, notifyPlayerRequired(args.getOrNull(0), "invalid-player")) ?: return
            val level = notifyNull(args.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 0 }, "invalid-amount")
            LevelService.setLevel(player, level)
            sender.sendMessage(message("set-level", "%player%" to player.name,
                "%amount%" to LevelService.level(player).toString()))
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> = when (args.size) {
            1 -> players(args[0])
            2 -> StringUtil.copyPartialMatches(args[1], listOf("0", "1", "10", "50"), mutableListOf())
            else -> emptyList()
        }
    }

    object SetTrack : Subcommand(plugin, "settrack", "royallevels.command.settrack", false) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            val player = loaded(sender, notifyPlayerRequired(args.getOrNull(0), "invalid-player")) ?: return
            val track = notifyNull(Tracks.getByID(args.getOrNull(1)?.lowercase()), "invalid-track")
            val value = notifyNull(args.getOrNull(2)?.toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() }, "invalid-amount")
            LevelService.setTrack(player, track, value)
            sender.sendMessage(message("set-track", "%player%" to player.name, "%track%" to track.name,
                "%amount%" to value.pretty()))
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> = when (args.size) {
            1 -> players(args[0])
            2 -> StringUtil.copyPartialMatches(args[1], Tracks.values().map { it.id }, mutableListOf())
            3 -> StringUtil.copyPartialMatches(args[2], listOf("0", "1", "10", "100"), mutableListOf())
            else -> emptyList()
        }
    }

    /** Adds to a counted track, the same as the give_track_progress effect. For command-only sources. */
    object GiveTrack : Subcommand(plugin, "givetrack", "royallevels.command.givetrack", false) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            val player = loaded(sender, notifyPlayerRequired(args.getOrNull(0), "invalid-player")) ?: return
            val track = notifyNull(Tracks.getByID(args.getOrNull(1)?.lowercase())?.takeIf { it.isCounted }, "invalid-track")
            val amount = notifyNull(if (args.size < 3) 1.0 else args[2].toDoubleOrNull()?.takeIf { it > 0 && it.isFinite() },
                "invalid-amount")
            if (!LevelService.giveTrackProgress(player, track, amount)) {
                sender.sendMessage(message("track-not-changed", "%player%" to player.name, "%track%" to track.name))
                return
            }
            sender.sendMessage(message("gave-track", "%player%" to player.name, "%track%" to track.name,
                "%amount%" to amount.pretty()))
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> = when (args.size) {
            1 -> players(args[0])
            2 -> StringUtil.copyPartialMatches(args[1], Tracks.values().filter { it.isCounted }.map { it.id }, mutableListOf())
            3 -> StringUtil.copyPartialMatches(args[2], listOf("1"), mutableListOf())
            else -> emptyList()
        }
    }

    object Recalc : Subcommand(plugin, "recalc", "royallevels.command.recalc", false) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            val lower = args.any { it.equals(LOWER, ignoreCase = true) }
            val name = args.firstOrNull { !it.equals(LOWER, ignoreCase = true) }
            if (name == null || name.equals("all", ignoreCase = true)) {
                val count = Bukkit.getOnlinePlayers().count { LevelService.recalc(it, lower) }
                sender.sendMessage(message("recalculated-all-players", "%amount%" to count.toString()))
                return
            }
            val player = loaded(sender, notifyPlayerRequired(name, "invalid-player")) ?: return
            LevelService.recalc(player, lower)
            sender.sendMessage(message("recalculated-player", "%player%" to player.name,
                "%level%" to LevelService.level(player).toString()))
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> =
            when (args.size) {
                1 -> StringUtil.copyPartialMatches(args[0],
                    listOf("all") + Bukkit.getOnlinePlayers().map { it.name }, mutableListOf())
                2 -> StringUtil.copyPartialMatches(args[1], listOf(LOWER), mutableListOf())
                else -> emptyList()
            }

        /** Lets levels come down to what the XP is worth, whatever keep-level-on-xp-loss says. */
        private const val LOWER = "--lower"
    }

    object Reset : Subcommand(plugin, "reset", "royallevels.command.reset", false) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            val target = notifyPlayerRequired(args.getOrNull(0), "invalid-player")
            // a saved value that cannot be read never loads, and this is what repairs it
            val player = if (LevelService.isUnreadable(target)) target else loaded(sender, target) ?: return
            if (!LevelService.reset(player)) {
                sender.sendMessage(message("not-loaded", "%player%" to player.name))
                return
            }
            sender.sendMessage(message("reset-player", "%player%" to player.name))
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> =
            if (args.size == 1) players(args[0]) else emptyList()
    }

    /** /royallevels season start <name> | end | info. Runs on the database thread, answers on the main thread. */
    object SeasonCommand : Subcommand(plugin, "season", "royallevels.command.season", false) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            val store = levels.store()
            val executor = levels.dbExecutor()
            if (store == null || executor == null) {
                sender.sendMessage(message("storage-error"))
                return
            }
            val action = args.getOrNull(0)?.lowercase()
            val work: () -> Season? = when (action) {
                "start" -> {
                    val name = args.drop(1).joinToString(" ").trim()
                    if (name.isEmpty()) {
                        sender.sendMessage(message("invalid-command"))
                        return
                    }
                    { store.database().tx().inTransaction { tx -> store.startSeason(tx, name) } }
                }
                "end" -> { { store.database().tx().inTransaction { tx -> store.endSeason(tx) } } }
                "info", null -> { { store.database().tx().inTransaction { tx -> store.activeSeason(tx) } } }
                else -> {
                    sender.sendMessage(message("invalid-command"))
                    return
                }
            }

            // rows are written every leaderboard update-interval; queue them now so the season uses current XP
            LevelService.flushAll()
            val future = executor.submit<Season?>("season $action", Callable { work() })
            val answer = { season: Season?, error: Throwable? ->
                when {
                    error != null -> {
                        levels.logger.warning("Season command failed: ${error.message}")
                        sender.sendMessage(message("storage-error"))
                    }
                    season == null -> sender.sendMessage(message("no-season"))
                    action == "start" -> {
                        levels.logger.info("Season '${season.name()}' started by ${sender.name}.")
                        sender.sendMessage(message("season-started", "%season%" to season.name()))
                    }
                    action == "end" -> {
                        levels.logger.info("Season '${season.name()}' ended by ${sender.name}.")
                        sender.sendMessage(message("season-ended", "%season%" to season.name()))
                    }
                    else -> sender.sendMessage(message("season-info", "%season%" to season.name(),
                        "%date%" to SimpleDateFormat("yyyy-MM-dd HH:mm").format(Date(season.startedAt()))))
                }
                Boards.refreshAll()
            }
            if (sender is Player) {
                future.whenComplete { season: Season?, error: Throwable? ->
                    Bukkit.getScheduler().runTask(levels, Runnable { answer(season, error) })
                }
            } else {
                // the console and RCON only show what is sent before the command returns, so wait for it
                val result = try {
                    future.get(10, TimeUnit.SECONDS) to null
                } catch (e: Exception) {
                    null to (e.cause ?: e)
                }
                answer(result.first, result.second)
            }
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> =
            if (args.size == 1) StringUtil.copyPartialMatches(args[0], listOf("start", "end", "info"), mutableListOf())
            else emptyList()
    }
}
