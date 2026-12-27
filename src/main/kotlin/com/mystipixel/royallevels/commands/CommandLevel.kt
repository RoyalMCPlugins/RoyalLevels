package com.mystipixel.royallevels.commands

import com.mystipixel.royallevels.gui.Menus
import com.mystipixel.royallevels.hooks.Boards
import com.mystipixel.royallevels.hooks.ProfileHook
import com.mystipixel.royallevels.level.LevelService
import com.mystipixel.royallevels.level.LevelSettings
import com.mystipixel.royallevels.plugin
import com.mystipixel.royallevels.pretty
import com.mystipixel.royallevels.seasons.Seasons
import com.mystipixel.royallevels.storage.Season
import com.willfp.eco.core.command.impl.PluginCommand
import com.willfp.eco.core.command.impl.Subcommand
import com.willfp.eco.core.leaderboard.Leaderboards
import com.willfp.eco.core.placeholder.context.placeholderContext
import com.willfp.eco.util.StringUtils
import com.willfp.eco.util.formatEco
import com.willfp.eco.util.savedDisplayName
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.util.StringUtil
import java.util.concurrent.Callable

/** /level opens the menu, /level <player> shows someone's level, /level top shows a leaderboard. */
object CommandLevel : PluginCommand(
    plugin,
    "level",
    "royallevels.command.level",
    false
) {
    init {
        addSubcommand(CommandTop)
    }

    override fun onExecute(sender: CommandSender, args: List<String>) {
        if (args.isEmpty()) {
            if (sender !is Player) {
                sender.sendMessage(plugin.langYml.getMessage("not-player"))
                return
            }
            if (ProfileHook.isClosed(sender)) {
                sender.sendMessage(plugin.langYml.getMessage("profile-closed"))
                return
            }
            Menus.openMain(sender)
            return
        }

        if (!sender.hasPermission("royallevels.command.level.others")) {
            sender.sendMessage(plugin.langYml.getMessage("no-permission"))
            return
        }
        OfflineLevels.find(sender, args[0], online = { target ->
            if (LevelService.isLoaded(target)) {
                show(sender, target.savedDisplayName, LevelService.level(target), LevelService.totalXp(target))
            } else {
                sender.sendMessage(plugin.langYml.getMessage("not-loaded").replace("%player%", target.name))
            }
        }, offline = {
            val now = OfflineLevels.counted(it)
            show(sender, it.name(), now.level(), now.totalXp())
        })
    }

    private fun show(sender: CommandSender, name: String, level: Int, totalXp: Double) {
        sender.sendMessage(
            plugin.langYml.getMessage("other-level", StringUtils.FormatOption.WITHOUT_PLACEHOLDERS)
                .replace("%player%", name)
                .replace("%level%", level.toString())
                .replace("%total_xp%", totalXp.pretty())
                .formatEco()
        )
    }

    override fun tabComplete(sender: CommandSender, args: List<String>): List<String> {
        if (args.size != 1) {
            return emptyList()
        }
        val options = mutableListOf("top")
        if (sender.hasPermission("royallevels.command.level.others")) {
            options += Bukkit.getOnlinePlayers().map { it.name }
        }
        return StringUtil.copyPartialMatches(args[0], options, mutableListOf())
    }

    override fun getAliases(): List<String> = listOf("levels")

    private val BOARDS = listOf("level", "ironman", "season")
    private const val MAX_PAGE = 100_000

    object CommandTop : Subcommand(
        plugin,
        "top",
        "royallevels.command.top",
        false
    ) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            val boardId = args.getOrNull(0)?.lowercase()?.takeIf { it in BOARDS }
            val rest = if (boardId == null) args else args.drop(1)
            if (boardId == "season" && rest.isNotEmpty()) {
                val past = pastSeason(rest)
                if (past != null) {
                    showPast(sender, past.first, past.second)
                    return
                }
                if (rest[0].toIntOrNull() == null) {
                    sender.sendMessage(plugin.langYml.getMessage("invalid-season"))
                    return
                }
            }
            val pageArg = rest.getOrNull(0)
            val page = pageArg?.toIntOrNull()?.coerceIn(1, MAX_PAGE) ?: 1
            if (pageArg != null && pageArg.toIntOrNull() == null) {
                sender.sendMessage(plugin.langYml.getMessage("invalid-command"))
                return
            }
            val id = boardId ?: "level"
            val board = when (id) {
                "ironman" -> Boards.ironman
                "season" -> Boards.season
                else -> Boards.level
            }
            if (board == null) {
                val off = !plugin.configYml.getBool("leaderboard.enabled")
                sender.sendMessage(plugin.langYml.getMessage(if (off) "leaderboard-disabled" else "storage-error"))
                return
            }

            val offset = (page - 1) * 10
            val lines = mutableListOf<String>()
            for (position in (offset + 1)..(offset + 10)) {
                val entry = board.getTop(position) ?: continue
                // the season board ranks level XP gained, not a level
                lines += if (id == "season") {
                    plugin.langYml.getString("season-top-line-format")
                        .replace("%xp%", entry.value.pretty())
                } else {
                    plugin.langYml.getString("top-line-format")
                        .replace("%level%", LevelSettings.snapshot.table.progress(entry.value).level().toString())
                }
                    .replace("%rank%", entry.position.toString())
                    .replace("%player%", entry.player.savedDisplayName)
            }
            send(sender, id, lines)
        }

        /** The ended season named by the arguments, and the page after its name. The newest one of that name. */
        private fun pastSeason(args: List<String>): Pair<Season, Int>? {
            fun find(words: List<String>) = Seasons.known.firstOrNull {
                !it.active() && it.name().equals(words.joinToString(" "), ignoreCase = true)
            }
            find(args)?.let { return it to 1 }
            val page = args.last().toIntOrNull() ?: return null
            return find(args.dropLast(1))?.let { it to page.coerceIn(1, MAX_PAGE) }
        }

        /** The final standings, which stay as they were when the season ended. */
        private fun showPast(sender: CommandSender, season: Season, page: Int) {
            val store = levels.store() ?: return
            val executor = levels.dbExecutor() ?: return
            answerLater(sender, executor.submit("season standings", Callable {
                store.database().tx().inTransaction { tx -> store.results(tx, season, (page - 1) * 10, 10) }
                    .ifEmpty { store.oldResults(season, (page - 1) * 10, 10) }
            })) { results, error ->
                if (results == null) {
                    plugin.logger.warning("Could not read the standings of '${season.name()}': ${error?.message}")
                    sender.sendMessage(plugin.langYml.getMessage("storage-error"))
                    return@answerLater
                }
                send(sender, "season", results.map {
                    plugin.langYml.getString("season-top-line-format")
                        .replace("%xp%", it.xp().pretty())
                        .replace("%rank%", it.position().toString())
                        .replace("%player%", it.name().ifEmpty { Bukkit.getOfflinePlayer(it.player()).savedDisplayName })
                }, season.name())
            }
        }

        private fun send(sender: CommandSender, board: String, found: List<String>, season: String? = null) {
            val lines = found.toMutableList()
            if (lines.isEmpty()) {
                lines += Leaderboards.getNoRecordsMessage(plugin)
            }

            val messages = plugin.langYml.getStrings("top.format").toMutableList()
            val index = messages.indexOf("%lines%")
            if (index != -1) {
                messages.removeAt(index)
                messages.addAll(index, lines)
            }
            val boardName = season ?: plugin.langYml.getString("top.boards.$board")
            for (message in messages) {
                sender.sendMessage(
                    message.replace("%board%", boardName)
                        .formatEco(placeholderContext(player = sender as? Player))
                )
            }
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> = when (args.size) {
            1 -> StringUtil.copyPartialMatches(args[0], BOARDS + listOf("1", "2", "3"), mutableListOf())
            2 -> StringUtil.copyPartialMatches(args[1], listOf("1", "2", "3") + if (args[0].equals("season", true)) {
                Seasons.known.filter { !it.active() }.map { it.name() }
            } else {
                emptyList()
            }, mutableListOf())
            else -> emptyList()
        }
    }
}
