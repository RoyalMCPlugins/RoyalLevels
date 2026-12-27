package com.mystipixel.royallevels.seasons

import com.mystipixel.royalcommon.config.Yaml
import com.mystipixel.royalcommon.storage.Dialect
import com.mystipixel.royallevels.core.SeasonCalendar
import com.mystipixel.royallevels.hooks.Boards
import com.mystipixel.royallevels.hooks.ProfileHook
import com.mystipixel.royallevels.level.LevelService
import com.mystipixel.royallevels.plugin
import com.mystipixel.royallevels.pretty
import com.mystipixel.royallevels.storage.Season
import com.mystipixel.royallevels.storage.SeasonResult
import com.mystipixel.royallevels.storage.Store
import com.willfp.eco.core.config.interfaces.Config
import com.willfp.eco.util.formatEco
import com.willfp.libreforge.NamedValue
import com.willfp.libreforge.ViolationContext
import com.willfp.libreforge.effects.Chain
import com.willfp.libreforge.effects.Effects
import com.willfp.libreforge.effects.executors.impl.NormalExecutorFactory
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Date
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.function.IntPredicate

/**
 * Season rewards and the season calendar of config.yml. Final standings and who still has to get a reward are in
 * the database, so a player who is offline when a season ends gets the reward when they next play.
 */
object Seasons {

    /** One entry of season-rewards. [chain] is null when its effects did not load. */
    private class Reward(val from: Int, val to: Int, val chain: Chain?) {
        fun covers(position: Int): Boolean = position in from..to
    }

    @Volatile
    private var rewards: List<Reward> = emptyList()

    @Volatile
    private var calendar: List<SeasonCalendar.Entry> = emptyList()

    /** Every season, newest first, as of the last look at the database. For names and tab completion. */
    @Volatile
    var known: List<Season> = emptyList()
        private set

    @Volatile
    private var looked = false

    /** Whether it is known that no season is running, so XP earned now belongs to none. */
    val noneRunning: Boolean
        get() = looked && known.none { it.active() }

    /** On a network another server may start or end a season: this one hears of it with every leaderboard update. */
    fun keepUp() {
        if (plugin.store()?.database()?.dialect() == Dialect.MYSQL) {
            refreshKnown()
        }
    }

    /** The season on the season board: the running one, else the last one. */
    fun shown(): Season? = known.firstOrNull { it.active() } ?: known.firstOrNull()

    /** Whether finishing a season in a position is rewarded. */
    val rewarded = IntPredicate { position -> rewards.any { it.covers(position) } }

    // while an entry is broken its positions wait, so nobody is marked as rewarded without getting anything
    private val payable = IntPredicate { position ->
        val matching = rewards.filter { it.covers(position) }
        matching.isNotEmpty() && matching.none { it.chain == null }
    }

    private class Claimed(val profile: String, val claim: Store.Claim)

    // Rewards marked as given in the database but not handed out yet. Kept here instead of in a scheduled task,
    // which a reload would cancel.
    private val claimed = ConcurrentHashMap<UUID, Claimed>()

    private var loaded = false

    // look for rewards of everyone online on the next tick of the task below
    @Volatile
    private var recheck = false

    fun reload() {
        // a file that is not valid YAML reads as empty, and a season that ended meanwhile would reward nobody
        if (loaded && Yaml.problem(plugin.dataFolder.resolve("config.yml"), "config.yml") != null) {
            plugin.logger.severe("config.yml is not valid YAML; keeping the last good season-rewards and seasons.")
            return
        }
        loaded = true
        rewards = plugin.configYml.getSubsections("season-rewards").mapIndexed { index, config ->
            val chain = Effects.compileChain(
                config.getSubsections("effects"),
                NormalExecutorFactory.create(),
                ViolationContext(plugin, "config.yml season-rewards entry ${index + 1}")
            )
            val broken = chain == null || chain.size < config.getSubsections("effects").size || chain.isEmpty()
            if (broken) {
                plugin.logger.severe("config.yml season-rewards entry ${index + 1} has effects that did not load. " +
                        "The players it is for keep their reward waiting until it is fixed and reloaded.")
            }
            Reward(
                config.getIntOrNull("start-position") ?: 1,
                config.getIntOrNull("end-position") ?: Int.MAX_VALUE,
                chain?.takeUnless { broken }
            )
        }
        calendar = plugin.configYml.getSubsections("seasons").mapNotNull(::entry)
        refreshKnown()
        recheck = true
    }

    private fun entry(config: Config): SeasonCalendar.Entry? {
        val name = config.getString("name").trim()
        if (name.isEmpty() || name.length > MAX_NAME) {
            plugin.logger.warning("config.yml seasons: a season needs a name of 1 to $MAX_NAME characters; it is skipped.")
            return null
        }
        val start = date(config, "start")
        if (start == null) {
            plugin.logger.warning("config.yml seasons: '$name' needs a start such as \"2027-01-01 00:00\"; it is skipped.")
            return null
        }
        val end = date(config, "end")
        if (config.has("end") && (end == null || end <= start)) {
            plugin.logger.warning("config.yml seasons: the end of '$name' is not a date after its start; it is skipped.")
            return null
        }
        return SeasonCalendar.Entry(name, start, end)
    }

    private fun date(config: Config, key: String): Long? {
        val raw = config.get(key) ?: return null
        val time = if (raw is Date) {
            // YAML turns a date without quotes into midnight UTC
            LocalDateTime.ofInstant(raw.toInstant(), ZoneOffset.UTC)
        } else {
            val text = raw.toString().trim()
            try {
                LocalDateTime.parse(text, DateTimeFormatter.ofPattern("yyyy-MM-dd H:mm"))
            } catch (_: DateTimeParseException) {
                try {
                    LocalDate.parse(text).atStartOfDay()
                } catch (_: DateTimeParseException) {
                    return null
                }
            }
        }
        return time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    fun startTasks() {
        plugin.scheduler.global().runTimer(20, 20) { deliver() }
        plugin.scheduler.global().runTimer(100, 1200) { followCalendar() }
    }

    // ---- calendar ----

    private fun followCalendar() {
        val entries = calendar
        val store = plugin.store() ?: return
        val executor = plugin.dbExecutor() ?: return
        if (entries.isEmpty()) {
            refreshKnown()
            return
        }
        // so a season that starts or ends now uses the XP players have now
        LevelService.flushAll()
        executor.submit("season calendar", Callable {
            store.database().tx().inTransaction { tx ->
                store.lockSeasons(tx)
                val seasons = store.seasons(tx)
                val action = SeasonCalendar.decide(
                    entries,
                    seasons.map { SeasonCalendar.Started(it.name(), it.startedAt(), it.endedAt()) },
                    store.now(tx)
                )
                val start = action.start()
                when {
                    start != null -> store.startSeason(tx, start.name(), rewarded)
                    action.end() -> store.endSeason(tx, rewarded)
                    else -> null
                }
            }
        }).whenComplete { changed: Season?, error: Throwable? ->
            if (error != null) {
                plugin.logger.warning("Could not check the season calendar: ${error.message}")
            } else if (changed != null) {
                plugin.logger.info("Season '${changed.name()}' ${if (changed.active()) "started" else "ended"} by the " +
                        "calendar in config.yml.")
                changed()
            } else {
                refreshKnown()
            }
        }
    }

    /** A season started or ended: the boards, the list of seasons and the rewards follow. Any thread. */
    fun changed() {
        refreshKnown()
    }

    /** Rewards of players online here may have become free to give. */
    fun lookAgain() {
        recheck = true
    }

    private fun refreshKnown() {
        val store = plugin.store() ?: return
        plugin.dbExecutor()?.submit("list seasons") {
            val old = known
            val now = store.database().tx().inTransaction { tx -> store.seasons(tx) }
            known = now
            looked = true
            if (old != now) {
                // possibly by another server that shares the database: winners online here get their reward too
                recheck = true
                Boards.refreshAll()
            }
        }
    }

    // ---- rewards ----

    /** Looks for waiting rewards of everyone online. */
    private fun checkOnline() {
        for (player in Bukkit.getOnlinePlayers()) {
            LevelService.session(player)?.profile?.let { check(player, it, tellWaiting = false) }
        }
    }

    /** Looks for rewards waiting for a player on the profile they are on. */
    fun check(player: Player, profile: String, tellWaiting: Boolean) {
        if (rewards.isEmpty()) {
            return
        }
        val uuid = player.uniqueId
        val takesUnowned = ProfileHook.takesUnowned(player)
        val store = plugin.store() ?: return
        plugin.dbExecutor()?.submit("season rewards") {
            if (claimed.containsKey(uuid)) {
                recheck = true // the last ones are handed out within a second
                return@submit
            }
            val claim = store.database().tx().inTransaction { tx ->
                store.claimRewards(tx, uuid, profile, takesUnowned, payable)
            }
            for (result in claim.now()) {
                // marked as given from here on, so if the server crashes in the next second this line is the trace
                plugin.logger.info("Season '${result.season()}': giving $uuid the reward for position " +
                        "${result.position()} on profile $profile.")
            }
            val tell = tellWaiting && !ProfileHook.isPerPlayer
            if (claim.now().isNotEmpty() || (tell && claim.elsewhere().isNotEmpty())) {
                claimed[uuid] = Claimed(profile, if (tell) claim else Store.Claim(claim.now(), emptyList()))
            }
            if (tell) {
                freeFromLostProfiles(store, uuid, claim.elsewhere().map { it.profileKey() }.filterNot(Store::isUnowned).toSet())
            }
        }
    }

    /** A profile that went away while this server was not told, as in a crash, must not keep a reward for good. */
    private fun freeFromLostProfiles(store: Store, uuid: UUID, keys: Set<String>) {
        if (keys.isEmpty()) {
            return
        }
        ProfileHook.profilesOf(uuid).thenAccept { owned ->
            val lost = keys - owned
            if (owned.isEmpty() || lost.isEmpty()) {
                return@thenAccept
            }
            plugin.dbExecutor()?.submit("season rewards") {
                store.database().tx().inTransaction { tx ->
                    lost.forEach { store.freeRewards(tx, uuid, it) }
                    null
                }
                recheck = true
            }
        }
    }

    private fun deliver() {
        if (recheck) {
            recheck = false
            checkOnline()
        }
        for (uuid in claimed.keys) {
            val entry = claimed.remove(uuid) ?: continue
            val player = Bukkit.getPlayer(uuid)
            val session = player?.let { LevelService.session(it) }
            if (player == null || session == null || !session.ready || session.profile != entry.profile
                || ProfileHook.profileKey(player) != entry.profile) {
                // gone, or on another profile by now: it waits for the next time
                release(uuid, entry.claim.now())
                continue
            }
            for (result in entry.claim.now()) {
                give(player, result)
            }
            for (result in entry.claim.elsewhere()) {
                player.sendMessage(message(if (Store.isUnowned(result.profileKey())) "season-reward-waiting-ironman"
                    else "season-reward-waiting", result))
            }
        }
    }

    private fun give(player: Player, result: SeasonResult) {
        val matching = rewards.filter { it.covers(result.position()) }
        if (matching.isEmpty() || matching.any { it.chain == null }) {
            // changed by a reload in the meantime
            release(player.uniqueId, listOf(result))
            return
        }
        player.sendMessage(message("season-reward", result))
        val values = listOf(
            NamedValue("position", result.position()),
            NamedValue("season", result.season()),
            NamedValue("xp", result.xp())
        )
        for (reward in matching) {
            LevelService.runSeasonReward(player, reward.chain ?: continue, result.position(), values)
        }
    }

    private fun message(key: String, result: SeasonResult): String = plugin.langYml.getMessage(key)
        .replace("%season%", result.season())
        .replace("%position%", result.position().toString())
        .replace("%xp%", result.xp().pretty())
        .formatEco()

    private fun release(uuid: UUID, results: List<SeasonResult>) {
        val store = plugin.store() ?: return
        if (results.isEmpty()) {
            return
        }
        plugin.logger.info("Season reward of $uuid put back: they left or changed profile. It waits for them.")
        plugin.dbExecutor()?.submit("season rewards") { putBack(store, uuid, results) }
    }

    private fun putBack(store: Store, uuid: UUID, results: List<SeasonResult>) {
        store.database().tx().inTransaction { tx ->
            results.forEach { store.releaseReward(tx, uuid, it.seasonId()) }
            null
        }
    }

    /** Puts back what was claimed but not handed out. Queued last, so it sees a claim still being made. */
    fun shutdown() {
        val store = plugin.store() ?: return
        plugin.dbExecutor()?.submit("season rewards") {
            for (uuid in claimed.keys) {
                claimed.remove(uuid)?.let { putBack(store, uuid, it.claim.now()) }
            }
        }
    }

    const val MAX_NAME = 64
}
