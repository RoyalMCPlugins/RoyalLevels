package com.mystipixel.royallevels.commands

import com.mystipixel.royalcommon.config.Yaml
import com.mystipixel.royallevels.generate.TrackGenerator
import com.mystipixel.royallevels.hooks.ProfileHook
import com.mystipixel.royallevels.level.LevelService
import com.mystipixel.royallevels.level.LevelSettings
import com.mystipixel.royallevels.plugin
import com.mystipixel.royallevels.pretty
import com.mystipixel.royallevels.rewards.Rewards
import com.mystipixel.royallevels.seasons.Seasons
import com.mystipixel.royallevels.storage.OfflineChange
import com.mystipixel.royallevels.storage.Season
import com.mystipixel.royallevels.tracks.Track
import com.mystipixel.royallevels.tracks.Tracks
import com.willfp.eco.core.EcoPlugin
import com.willfp.eco.core.command.impl.PluginCommand
import com.willfp.eco.core.command.impl.Subcommand
import com.willfp.eco.util.StringUtils
import com.willfp.eco.util.formatEco
import com.willfp.eco.util.toNiceString
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.util.StringUtil
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.UUID
import java.util.concurrent.Callable
import java.util.logging.Level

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
            .addSubcommand(Inspect)
            .addSubcommand(Generate)
            .addSubcommand(SkyblockRemoved)
            .addSubcommand(HandBack)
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
        sender.sendMessage(message(if (ProfileHook.isClosed(player)) "profile-closed" else "not-loaded",
            "%player%" to player.name))
        return null
    }

    object Reload : Subcommand(plugin, "reload", "royallevels.command.reload", false) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            // eco throws in the middle of a reload on a config.yml that is not valid YAML
            Yaml.problem(plugin.dataFolder.resolve("config.yml"), "config.yml")?.let { problem ->
                sender.sendMessage(message("reload-broken-config", "%problem%" to problem))
                return
            }
            LevelSettings.sayAgain()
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
            notifyNull(args.getOrNull(0), "invalid-player")
            val amount = notifyNull(args.getOrNull(1)?.toDoubleOrNull()?.takeIf { it > 0 && it.isFinite() }, "invalid-amount")
            OfflineLevels.find(sender, args[0], online = { target ->
                val player = loaded(sender, target) ?: return@find
                // admin XP is exact: no multipliers, no disabled-world check
                if (!LevelService.giveLevelXp(player, amount, multiply = false)) {
                    sender.sendMessage(message("invalid-amount"))
                    return@find
                }
                sender.sendMessage(message("gave-level-xp", "%player%" to player.name, "%amount%" to amount.pretty()))
            }, offline = { target ->
                OfflineLevels.change(sender, target, OfflineChange.Kind.GIVE, amount) {
                    sender.sendMessage(message("gave-level-xp-offline", "%player%" to target.name(),
                        "%amount%" to amount.pretty()))
                }
            })
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> = when (args.size) {
            1 -> players(args[0])
            2 -> StringUtil.copyPartialMatches(args[1], listOf("10", "100", "1000"), mutableListOf())
            else -> emptyList()
        }
    }

    object SetLevel : Subcommand(plugin, "set", "royallevels.command.set", false) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            notifyNull(args.getOrNull(0), "invalid-player")
            val level = notifyNull(args.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 0 }, "invalid-amount")
            OfflineLevels.find(sender, args[0], online = { target ->
                val player = loaded(sender, target) ?: return@find
                LevelService.setLevel(player, level)
                sender.sendMessage(message("set-level", "%player%" to player.name,
                    "%amount%" to LevelService.level(player).toString()))
            }, offline = { target ->
                val table = LevelSettings.snapshot.table
                val reachable = level.coerceAtMost(table.maxLevel())
                if (table.totalFor(reachable).isInfinite()) {
                    sender.sendMessage(message("invalid-amount"))
                    return@find
                }
                OfflineLevels.change(sender, target, OfflineChange.Kind.SET, reachable.toDouble()) {
                    sender.sendMessage(message("set-level-offline", "%player%" to target.name(),
                        "%amount%" to reachable.toString()))
                }
            })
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
            OfflineLevels.find(sender, args.getOrNull(0), online = { target ->
                // a saved value that cannot be read never loads, and this is what repairs it
                val player = if (LevelService.isUnreadable(target)) target else loaded(sender, target) ?: return@find
                if (!LevelService.reset(player)) {
                    sender.sendMessage(message("not-loaded", "%player%" to player.name))
                    return@find
                }
                sender.sendMessage(message("reset-player", "%player%" to player.name))
            }, offline = { target ->
                OfflineLevels.change(sender, target, OfflineChange.Kind.RESET, 0.0) {
                    sender.sendMessage(message("reset-player-offline", "%player%" to target.name()))
                }
            })
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> =
            if (args.size == 1) players(args[0]) else emptyList()
    }

    /** Why a track does not move for a player; without a track, every read track that gives no number. */
    object Inspect : Subcommand(plugin, "inspect", "royallevels.command.inspect", false) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            val target = notifyPlayerRequired(args.getOrNull(0), "invalid-player")
            if (LevelService.isUnreadable(target)) {
                sender.sendMessage(message("inspect-unreadable", "%player%" to target.name))
                return
            }
            val player = loaded(sender, target) ?: return
            if (args.size > 1) {
                val track = notifyNull(Tracks.getByID(args[1].lowercase()), "invalid-track")
                show(sender, player, track)
                return
            }
            val stuck = Tracks.values().sortedBy { it.id }.filter {
                LevelService.inspect(player, it)?.reason in listOf("not-a-number", "conditions")
            }
            sender.sendMessage(message("inspect-player",
                "%player%" to player.name,
                "%profile%" to (LevelService.session(player)?.profile ?: ""),
                "%level%" to LevelService.level(player).toString(),
                "%total_xp%" to LevelService.totalXp(player).pretty(),
                "%bonus_xp%" to LevelService.bonusXp(player).pretty(),
                "%tracks%" to Tracks.values().size.toString(),
                "%stuck%" to stuck.size.toString()))
            for (track in stuck.take(MAX_STUCK)) {
                show(sender, player, track)
            }
        }

        private fun show(sender: CommandSender, player: Player, track: Track) {
            val found = LevelService.inspect(player, track) ?: return
            val next = if (found.tier >= track.maxTier) Double.POSITIVE_INFINITY else track.ladder.requirement(found.tier + 1)
            val reason = plugin.langYml.getString("inspect.reasons.${found.reason}")
            for (line in plugin.langYml.getStrings("inspect.format")) {
                // formatted first: what a placeholder gave is shown as it is
                sender.sendMessage(line.replace("%reason%", reason).formatEco()
                    .replace("%track%", track.id)
                    .replace("%value%", track.valueExpression ?: "count-methods")
                    .replace("%text%", found.reading?.text?.take(100) ?: "-")
                    .replace("%number%", found.reading?.let { it.value?.pretty() ?: "?" } ?: "-")
                    .replace("%stored%", found.stored.pretty())
                    .replace("%tier%", found.tier.toString())
                    .replace("%max_tier%", track.maxTier.toString())
                    .replace("%next_required%", next.pretty())
                    .replace("%xp_earned%", track.ladder.xpAt(found.tier).pretty())
                    .replace("%xp_total%", track.ladder.totalXp().pretty()))
            }
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> = when (args.size) {
            1 -> players(args[0])
            2 -> StringUtil.copyPartialMatches(args[1], Tracks.values().map { it.id }, mutableListOf())
            else -> emptyList()
        }

        private const val MAX_STUCK = 10
    }

    /** Writes track files for what the other plugins on this server have. Nothing loads until a reload. */
    object Generate : Subcommand(plugin, "generate", "royallevels.command.generate", false) {
        private fun generator() = TrackGenerator(
            levels.dataFolder.parentFile,
            levels.dataFolder,
            {
                when (it) {
                    TrackGenerator.GARDEN_PLUGIN -> gardenPerProfile()
                    TrackGenerator.CONTESTS_PER_PROFILE -> contestsPerProfile()
                    else -> Bukkit.getPluginManager().isPluginEnabled(it)
                }
            },
            { levels.configYml.get("generate.${it.id()}")?.toString() }
        )

        /** RoyalContests keeps its records per profile since the version whose API can name the profile. */
        private fun contestsPerProfile(): Boolean {
            val contests = Bukkit.getPluginManager().getPlugin("RoyalContests") ?: return false
            return runCatching {
                Class.forName("com.mystipixel.royalcontests.api.RoyalContestsApi", false, contests.javaClass.classLoader)
                    .getMethod("profile", UUID::class.java)
            }.isSuccess
        }

        /**
         * RoyalGarden is an extension of RoyalSkyblock. Before 2026.52 a player had one Garden for all profiles, so every
         * new profile would be paid for it again. Its numbers are only there with PlaceholderAPI.
         */
        private fun gardenPerProfile(): Boolean {
            val skyblock = Bukkit.getPluginManager().getPlugin("RoyalSkyblock") as? EcoPlugin ?: return false
            val garden = skyblock.extensionLoader.loadedExtensions.firstOrNull { it.name == TrackGenerator.GARDEN_PLUGIN }
                ?: return false
            val version = garden.version.split('.', '-').map { it.toIntOrNull() ?: 0 }
            return skyblock.isEnabled && Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")
                    && (version.getOrElse(0) { 0 } * 100 + version.getOrElse(1) { 0 }) >= 202652
        }

        override fun onExecute(sender: CommandSender, args: List<String>) {
            val generator = generator()
            val available = generator.available()
            val wanted = args.getOrNull(0)?.takeUnless { it.equals("all", ignoreCase = true) }
            val sources = if (wanted == null) available else available.filter { it.id().equals(wanted, ignoreCase = true) }
            if (sources.isEmpty()) {
                sender.sendMessage(message("generate-nothing", "%sources%" to available.joinToString(", ") { it.id() }))
                return
            }
            val result = try {
                generator.generate(sources)
            } catch (e: TrackGenerator.UnreadableTrackException) {
                sender.sendMessage(message("generate-unreadable", "%file%" to e.message.orEmpty()))
                return
            } catch (e: IOException) {
                levels.logger.log(Level.SEVERE, "Could not write the generated tracks", e)
                sender.sendMessage(message("generate-failed"))
                return
            }
            result.leftOut().forEach { levels.logger.warning("generate, left out: $it") }
            for ((source, amount) in result.written()) {
                sender.sendMessage(message("generated-source", "%source%" to source.id(), "%amount%" to amount.toString()))
            }
            sender.sendMessage(message("generated", "%amount%" to result.total().toString(),
                "%existing%" to result.existing().toString()))
            if (result.leftOut().isNotEmpty()) {
                sender.sendMessage(message("generate-left-out"))
            }
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> =
            if (args.size == 1) {
                StringUtil.copyPartialMatches(args[0], listOf("all") + generator().available().map { it.id() }, mutableListOf())
            } else {
                emptyList()
            }
    }

    /** Staff say that RoyalSkyblock will not come back, so that levels open again without profiles. */
    object SkyblockRemoved : Subcommand(plugin, "skyblock-removed", "royallevels.command.skyblock-removed", false) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            if (!args.getOrNull(0).equals("confirm", ignoreCase = true)) {
                sender.sendMessage(message("skyblock-removed-explain"))
                return
            }
            sender.sendMessage(message(try {
                if (ProfileHook.confirmRemoval(sender.name)) "skyblock-removed-confirmed" else "skyblock-still-here"
            } catch (e: IOException) {
                levels.logger.log(Level.SEVERE, "Could not write that RoyalSkyblock was removed", e)
                "storage-error"
            }))
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> =
            if (args.size == 1) StringUtil.copyPartialMatches(args[0], listOf("confirm"), mutableListOf()) else emptyList()
    }

    /** After that: season rewards that waited on a player's profiles, and the level staff can set again. */
    object HandBack : Subcommand(plugin, "hand-back", "royallevels.command.hand-back", false) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            if (!ProfileHook.isPerPlayer) {
                sender.sendMessage(message("hand-back-not-now"))
                return
            }
            val name = notifyNull(args.getOrNull(0), "invalid-player")
            val player = Bukkit.getPlayerExact(name)?.uniqueId
                ?: notifyNull(Bukkit.getOfflinePlayerIfCached(name)?.uniqueId, "invalid-player")
            val store = levels.store()
            val executor = levels.dbExecutor()
            if (store == null || executor == null) {
                sender.sendMessage(message("storage-error"))
                return
            }
            answerLater(sender, executor.submit("hand back", Callable {
                store.database().tx().inTransaction { tx -> store.handBack(tx, player) }
            })) { found, error ->
                if (found == null) {
                    levels.logger.log(Level.WARNING, "Could not hand back what $name had on profiles", error)
                    sender.sendMessage(message("storage-error"))
                    return@answerLater
                }
                val best = found.best()
                if (best == null && found.rewards() == 0) {
                    sender.sendMessage(message("hand-back-nothing", "%player%" to name))
                    return@answerLater
                }
                sender.sendMessage(message("handed-back", "%player%" to name, "%rewards%" to found.rewards().toString(),
                    "%level%" to (best?.level() ?: 0).toString(), "%total_xp%" to (best?.totalXp() ?: 0.0).pretty()))
                Seasons.lookAgain()
            }
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> =
            if (args.size == 1) players(args[0]) else emptyList()
    }

    /** /royallevels season start <name> | end | info | list. Runs on the database thread, answers on the main thread. */
    object SeasonCommand : Subcommand(plugin, "season", "royallevels.command.season", false) {
        override fun onExecute(sender: CommandSender, args: List<String>) {
            val store = levels.store()
            val executor = levels.dbExecutor()
            if (store == null || executor == null) {
                sender.sendMessage(message("storage-error"))
                return
            }
            val action = args.getOrNull(0)?.lowercase()
            if (action == "list") {
                answerLater(sender, executor.submit("list seasons", Callable {
                    store.database().tx().inTransaction { tx -> store.seasons(tx) }
                })) { seasons, _ -> list(sender, seasons) }
                return
            }
            val work: () -> Season? = when (action) {
                "start" -> {
                    val name = args.drop(1).joinToString(" ").trim()
                    if (name.isEmpty() || name.length > Seasons.MAX_NAME) {
                        sender.sendMessage(message("invalid-command"))
                        return
                    }
                    { store.database().tx().inTransaction { tx -> store.startSeason(tx, name, Seasons.rewarded) } }
                }
                "end" -> { { store.database().tx().inTransaction { tx -> store.endSeason(tx, Seasons.rewarded) } } }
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
            }
            if (action == "start" || action == "end") {
                // from the change itself, so it also happens when the console gave up waiting
                future.whenComplete { _: Season?, _: Throwable? -> Seasons.changed() }
            }
            answerLater(sender, future, answer = answer)
        }

        private fun list(sender: CommandSender, seasons: List<Season>?) {
            if (seasons == null) {
                sender.sendMessage(message("storage-error"))
                return
            }
            if (seasons.isEmpty()) {
                sender.sendMessage(message("no-seasons"))
                return
            }
            val format = SimpleDateFormat("yyyy-MM-dd HH:mm")
            for (season in seasons) {
                sender.sendMessage(message(if (season.active()) "season-list-running" else "season-list-ended",
                    "%season%" to season.name(),
                    "%start%" to format.format(Date(season.startedAt())),
                    "%end%" to (season.endedAt()?.let { format.format(Date(it)) } ?: "")))
            }
        }

        override fun tabComplete(sender: CommandSender, args: List<String>): List<String> =
            if (args.size == 1) StringUtil.copyPartialMatches(args[0], listOf("start", "end", "info", "list"), mutableListOf())
            else emptyList()
    }
}
