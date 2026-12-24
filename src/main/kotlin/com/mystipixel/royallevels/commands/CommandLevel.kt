package com.mystipixel.royallevels.commands

import com.mystipixel.royallevels.gui.Menus
import com.mystipixel.royallevels.hooks.Boards
import com.mystipixel.royallevels.level.LevelService
import com.mystipixel.royallevels.level.LevelSettings
import com.mystipixel.royallevels.plugin
import com.mystipixel.royallevels.pretty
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
            Menus.openMain(sender)
            return
        }

        if (!sender.hasPermission("royallevels.command.level.others")) {
            sender.sendMessage(plugin.langYml.getMessage("no-permission"))
            return
        }
        val target = notifyPlayerRequired(args[0], "invalid-player")
        if (!LevelService.isLoaded(target)) {
            sender.sendMessage(plugin.langYml.getMessage("not-loaded").replace("%player%", target.name))
            return
        }
        sender.sendMessage(
            plugin.langYml.getMessage("other-level", StringUtils.FormatOption.WITHOUT_PLACEHOLDERS)
                .replace("%player%", target.savedDisplayName)
                .replace("%level%", LevelService.level(target).toString())
                .replace("%total_xp%", LevelService.totalXp(target).pretty())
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

    object CommandTop : Subcommand(
        plugin,
        "top",
        "royallevels.command.top",
        false
    ) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            val boardId = args.getOrNull(0)?.lowercase()?.takeIf { it in BOARDS }
            val pageArg = args.getOrNull(if (boardId == null) 0 else 1)
            val page = pageArg?.toIntOrNull()?.coerceAtLeast(1) ?: 1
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
            if (lines.isEmpty()) {
                lines += Leaderboards.getNoRecordsMessage(plugin)
            }

            val messages = plugin.langYml.getStrings("top.format").toMutableList()
            val index = messages.indexOf("%lines%")
            if (index != -1) {
                messages.removeAt(index)
                messages.addAll(index, lines)
            }
            val boardName = plugin.langYml.getString("top.boards.$id")
            for (message in messages) {
                sender.sendMessage(
                    message.replace("%board%", boardName)
                        .formatEco(placeholderContext(player = sender as? Player))
                )
            }
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> = when (args.size) {
            1 -> StringUtil.copyPartialMatches(args[0], BOARDS + listOf("1", "2", "3"), mutableListOf())
            2 -> StringUtil.copyPartialMatches(args[1], listOf("1", "2", "3"), mutableListOf())
            else -> emptyList()
        }
    }
}
