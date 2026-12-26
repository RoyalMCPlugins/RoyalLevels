package com.mystipixel.royallevels.level

import com.mystipixel.royalcommon.storage.Tx
import com.mystipixel.royallevels.api.RoyalLevelsApi
import com.mystipixel.royallevels.api.event.PlayerLevelUpEvent
import com.mystipixel.royallevels.api.event.PlayerLevelXpGainEvent
import com.mystipixel.royallevels.api.event.PlayerTrackTierUpEvent
import com.mystipixel.royallevels.core.LevelData
import com.mystipixel.royallevels.core.PayPlan
import com.mystipixel.royallevels.core.Numbers
import com.mystipixel.royallevels.hooks.Boards
import com.mystipixel.royallevels.hooks.ProfileHook
import com.mystipixel.royallevels.libreforge.Elements
import com.mystipixel.royallevels.plugin
import com.mystipixel.royallevels.pretty
import com.mystipixel.royallevels.rewards.Rewards
import com.mystipixel.royallevels.seasons.Seasons
import com.mystipixel.royallevels.storage.OfflineChange
import com.mystipixel.royallevels.storage.ProfileRow
import com.mystipixel.royallevels.storage.Season
import com.mystipixel.royallevels.storage.Store
import com.mystipixel.royallevels.storage.StoredLevel
import com.mystipixel.royallevels.tracks.CountType
import com.mystipixel.royallevels.tracks.Track
import com.mystipixel.royallevels.tracks.Tracks
import com.willfp.eco.core.data.keys.PersistentDataKey
import com.willfp.eco.core.data.keys.PersistentDataKeyType
import com.willfp.eco.core.data.profile
import com.willfp.eco.core.integrations.afk.AFKManager
import com.willfp.eco.core.integrations.placeholder.PlaceholderManager
import com.willfp.eco.core.placeholder.context.placeholderContext
import com.willfp.eco.core.sound.PlayableSound
import com.willfp.eco.util.evaluateExpression
import com.willfp.eco.util.formatEco
import com.willfp.eco.util.toComponent
import com.willfp.eco.util.toNumeral
import com.willfp.libreforge.NamedValue
import com.willfp.libreforge.effects.Chain
import com.willfp.libreforge.toDispatcher
import com.willfp.libreforge.triggers.DispatchedTrigger
import com.willfp.libreforge.triggers.Trigger
import com.willfp.libreforge.triggers.TriggerData
import com.willfp.libreforge.updateHolders
import net.kyori.adventure.title.Title
import org.bukkit.Bukkit
import org.bukkit.ChatColor
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import java.time.Duration
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.function.Function

/**
 * Every player's level: loading it with their profile, reading and counting tracks, working out XP and
 * level, and running what a tier or level up runs. Main thread only, apart from the database work.
 */
object LevelService : Listener {

    /** Everything RoyalLevels stores per profile, in one eco value (see LevelData). */
    val DATA_KEY: PersistentDataKey<String> = PersistentDataKey(
        plugin.createNamespacedKey("data"),
        PersistentDataKeyType.STRING,
        ""
    )

    // after a join, eco and RoyalSkyblock are given this long to load the profile before it is read
    private const val JOIN_DELAY_TICKS = 40L
    private const val SWITCH_DELAY_TICKS = 5L
    private const val MAX_LOAD_ATTEMPTS = 60

    private val sessions = ConcurrentHashMap<UUID, Session>()

    // a gain_level_xp effect that gives level XP must not loop
    private var dispatchingGain = false

    // effects that give level XP call back into commit; past this depth the XP is kept but runs nothing more
    private const val MAX_COMMIT_DEPTH = 4
    private var commitDepth = 0

    fun session(player: Player): Session? = sessions[player.uniqueId]

    private fun ready(player: Player): Session? = sessions[player.uniqueId]?.takeIf { it.ready }

    // ---- loading ----

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        val session = Session(event.player.uniqueId)
        sessions[event.player.uniqueId] = session
        scheduleLoad(event.player, session, JOIN_DELAY_TICKS)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onQuit(event: PlayerQuitEvent) {
        val session = sessions.remove(event.player.uniqueId) ?: return
        session.token++
        flushRow(event.player, session)
        flushPaid(event.player, session)
    }

    /** RoyalSkyblock says a profile can be used, after a join or a switch. */
    fun profileLoaded(player: Player, key: String) {
        val session = sessions[player.uniqueId] ?: return
        if (!session.ready || session.profile != key) {
            profileChanged(player)
        }
    }

    /** RoyalSkyblock moved the player to another profile: forget everything and load the new one. */
    fun profileChanged(player: Player) {
        val session = sessions[player.uniqueId] ?: return
        flushRow(player, session)
        session.data = null
        session.profile = null
        session.rewardLevels = emptyMap()
        session.rewardsFor = 0
        session.nextSteps = null
        session.unreadable = null
        session.pendingReads.clear()
        player.toDispatcher().updateHolders()
        scheduleLoad(player, session, SWITCH_DELAY_TICKS)
    }

    /** A RoyalSkyblock profile was deleted: its line leaves the leaderboards with it. */
    fun profileDeleted(profileKey: String) {
        untilDone("delete profile $profileKey") { store, tx -> store.deleteProfile(tx, profileKey) }
    }

    /**
     * A member left a coop or was removed from it: they no longer rank with its profile. They may still be
     * on it for a moment, so the switch that follows must not write the row back.
     */
    fun coopMemberRemoved(member: UUID, profileKey: String) {
        sessions[member]?.takeIf { it.profile == profileKey }?.coopLeft = true
        untilDone(removal(member, profileKey)) { store, tx -> store.hideProfile(tx, member, profileKey) }
    }

    /** They were invited back: a removal the database has not heard of yet must not come after that. */
    fun coopMemberJoined(member: UUID, profileKey: String) {
        owed.remove(removal(member, profileKey))
    }

    private fun removal(member: UUID, profileKey: String) = "coop member $member removed from $profileKey"

    private class Owed(val label: String, val work: (Store, Tx) -> Unit) {
        @Volatile
        var failed = false
    }

    // RoyalSkyblock says these things once, so while the database is away they wait for the next leaderboard tick
    private val owed = ConcurrentHashMap<String, Owed>()

    private fun untilDone(label: String, work: (Store, Tx) -> Unit) {
        if (plugin.store() == null) {
            return
        }
        val job = Owed(label, work)
        owed[label] = job
        run(job)
    }

    private fun run(job: Owed) {
        val store = plugin.store() ?: return
        job.failed = false
        plugin.dbExecutor()?.submit(job.label, Callable {
            store.database().tx().inTransaction { tx ->
                if (owed[job.label] === job) { // else it no longer applies
                    job.work(store, tx)
                }
                null
            }
            Boards.markChanged()
            true
        })?.whenComplete { _: Boolean?, error: Throwable? ->
            if (error == null) {
                owed.remove(job.label, job)
            } else {
                job.failed = true
            }
        }
    }

    private fun retryOwed() {
        owed.values.filter { it.failed }.forEach(::run)
    }

    private fun scheduleLoad(player: Player, session: Session, delay: Long) {
        val token = ++session.token
        session.loadAttempts = 0
        plugin.scheduler.global().runLater(delay) { load(player, session, token) }
    }

    private fun load(player: Player, session: Session, token: Int) {
        if (session.token != token || !player.isOnline || sessions[player.uniqueId] !== session) {
            return
        }
        if (!LevelSettings.isLoaded()) {
            plugin.scheduler.global().runLater(20) { load(player, session, token) }
            return
        }
        val key = ProfileHook.profileKey(player)
        if (key == null) {
            if (ProfileHook.isClosed(player)) {
                // the console says why; it goes on by itself if RoyalSkyblock comes back
                plugin.scheduler.global().runLater(100) { load(player, session, token) }
            } else if (++session.loadAttempts <= MAX_LOAD_ATTEMPTS) {
                plugin.scheduler.global().runLater(20) { load(player, session, token) }
            } else {
                plugin.logger.warning("${player.name} still has no RoyalSkyblock profile after a minute; " +
                        "their level is not loaded this session.")
            }
            return
        }
        val raw = player.profile.read(DATA_KEY)
        val data = LevelData.decode(raw)
        session.unreadable = if (data == null) raw else null
        if (data == null) {
            plugin.logger.severe("${player.name}'s saved level on profile $key could not be read; it is left as it " +
                    "is and not changed this session. /royallevels reset ${player.name} starts it over. " +
                    "Saved value: $raw")
            checkReset(player, session)
            return
        }
        val ironman = ProfileHook.isIronman(player)
        val store = plugin.store()
        val executor = plugin.dbExecutor()
        if (LevelSettings.snapshot.perPlayer && store != null && executor != null) {
            executor.submit("paid level", Callable {
                store.database().tx().inTransaction { tx -> store.paidLevel(tx, player.uniqueId) }
            }).whenComplete { paid: Int?, error: Throwable? ->
                plugin.scheduler.global().run {
                    if (error != null) {
                        plugin.logger.warning("Could not read ${player.name}'s paid level-up effects (${error.message}); " +
                                "their level-up effects are held back until it can be read.")
                    }
                    finishLoad(player, session, token, key, ironman, data, raw, paid)
                }
            }
        } else {
            finishLoad(player, session, token, key, ironman, data, raw, null)
        }
    }

    /** [raw] is what [data] was read from; [paid] is the per-player record from the database, or null when it was not read. */
    private fun finishLoad(player: Player, session: Session, token: Int, key: String, ironman: Boolean,
                           data: LevelData, raw: String, paid: Int?) {
        if (session.token != token || !player.isOnline || sessions[player.uniqueId] !== session) {
            return
        }
        if (ProfileHook.profileKey(player) != key) {
            // switched again while the database answered
            scheduleLoad(player, session, SWITCH_DELAY_TICKS)
            return
        }
        session.profile = key
        session.coopLeft = false
        session.ironman = ironman
        session.data = data
        session.savedChanges = data.changes().toSet()
        session.pendingRow = PendingRow()
        session.readScheduled = false
        applyPaid(player, session, paid)
        session.totalXp = totalXp(data)
        // XP that changed while they were away came from the config, not from playing
        data.total()?.let { data.addOffSeason(session.totalXp - it) }
        applyRewards(session, data.level())
        player.toDispatcher().updateHolders()
        // what is saved, not what it would be saved as now: the first read below saves the difference
        session.lastEncoded = raw
        // a fresh row: the table may be new, or tier-xp may have changed while they were away
        session.rowDirty = true
        readAll(player, session)
        if (session.profile == key) {
            // first of all, because a line from before RoyalSkyblock brings along what waits for it
            flushRow(player, session)
            Seasons.check(player, key, tellWaiting = true)
            checkChanges(player, session)
        }
    }

    // ---- changes made while the player was offline ----

    /** A reset repairs a saved value that cannot be read, also one made while the player was offline. */
    private fun checkReset(player: Player, session: Session) {
        val raw = session.unreadable ?: return
        val key = ProfileHook.profileKey(player) ?: return
        val store = plugin.store() ?: return
        plugin.dbExecutor()?.submit("offline changes", Callable {
            store.database().tx().inTransaction { tx -> store.changes(tx, player.uniqueId, key, false) }
        })?.whenComplete { found: List<OfflineChange>?, _: Throwable? ->
            // one already carried out counts too when this value does not have it: a crash took that back
            val had = LevelData.salvageChanges(raw)
            if (found.isNullOrEmpty() || found.none { it.kind() == OfflineChange.Kind.RESET && it.id() !in had }) {
                return@whenComplete
            }
            plugin.scheduler.global().run {
                if (player.isOnline && sessions[player.uniqueId] === session && session.unreadable == raw
                    && ProfileHook.profileKey(player) == key) {
                    // it loads again after this, and then carries out what waits
                    resetUnreadable(player, raw, keepChanges = true)
                }
            }
        }
    }

    /** Looks for changes staff made to this profile while the player was offline, and carries them out. */
    private fun checkChanges(player: Player, session: Session) {
        val key = session.profile ?: return
        val store = plugin.store() ?: return
        plugin.dbExecutor()?.submit("offline changes", Callable {
            store.database().tx().inTransaction { tx ->
                store.changes(tx, player.uniqueId, key, false) to store.activeSeason(tx)
            }
        })?.whenComplete { answer: Pair<List<OfflineChange>, Season?>?, _: Throwable? ->
            val (found, season) = answer ?: return@whenComplete
            if (found.isEmpty()) {
                return@whenComplete
            }
            // dropped by a reload at worst: findChanges looks again
            plugin.scheduler.global().run {
                if (player.isOnline && sessions[player.uniqueId] === session && session.ready && session.profile == key) {
                    carryOut(player, session, key, found, season)
                }
            }
        }
    }

    /** Changes for players who are online by now, here or on another server when the command was used. */
    private fun findChanges() {
        val store = plugin.store() ?: return
        plugin.dbExecutor()?.submit("offline changes", Callable {
            store.database().tx().inTransaction { tx -> store.waitingChanges(tx) }
        })?.whenComplete { waiting: Map<UUID, Set<String>>?, _: Throwable? ->
            if (waiting.isNullOrEmpty()) {
                return@whenComplete
            }
            plugin.scheduler.global().run {
                for ((uuid, profiles) in waiting) {
                    val player = Bukkit.getPlayer(uuid) ?: continue
                    val session = sessions[uuid] ?: continue
                    if (session.ready && session.profile in profiles) {
                        checkChanges(player, session)
                    } else if (session.unreadable != null) {
                        checkReset(player, session)
                    }
                }
            }
        }
    }

    /**
     * The id of every change is saved in the same value as what it changed, so it happens once: a change that a
     * crash took back is not in the value that is loaded next, and is carried out again.
     */
    private fun carryOut(player: Player, session: Session, key: String, found: List<OfflineChange>, season: Season?) {
        val ids = found.map { it.id() }.toSet()
        val before = session.data ?: return
        before.changes(before.changes().filter { it in ids })
        val known = before.changes().toSet()
        val todo = found.filter { it.id() !in known }
        for (change in todo) {
            val data = session.data
            if (data == null || session.profile != key) {
                break // an effect moved them to another profile: the rest waits
            }
            data.addChange(change.id())
            when (change.kind()) {
                // given before the season that runs now started: the same as for a player who was online then
                OfflineChange.Kind.GIVE -> giveLevelXp(player, change.amount(), multiply = false,
                    offSeason = season != null && change.createdAt() < season.startedAt())
                OfflineChange.Kind.SET -> setLevel(player, change.amount().toInt())
                OfflineChange.Kind.RESET -> {
                    // gone since the command, unless this session wrote it again before it got here
                    deleteRow(player.uniqueId, key, keepChanges = true)
                    startOver(player, session)
                }
            }
        }
        // saves the ids also when nothing changed, for example because another plugin cancelled the XP
        commit(player, session, emptyList(), quiet = true)
        val done = session.data?.takeIf { session.profile == key }?.changes()?.toSet() ?: return
        val saved = session.savedChanges.filter { it in ids }
        val carriedOut = todo.map { it.id() }.filter { it in done }
        if (carriedOut.isNotEmpty()) {
            plugin.logger.info("Carried out ${carriedOut.size} change(s) made to ${player.name}'s level while they were offline.")
        }
        if (carriedOut.isNotEmpty()) {
            // before the changes stop counting as waiting, or an offline look at the level after a crash misses them
            flushRow(player, session)
        }
        val store = plugin.store() ?: return
        plugin.dbExecutor()?.submit("offline changes") {
            store.database().tx().inTransaction { tx ->
                store.settleChanges(tx, carriedOut, known, saved)
                null
            }
        }
    }

    /**
     * Takes in the per-player record of paid level-up effects. The profile's own record is a lower bound:
     * those levels were paid, whatever the table says (a deleted or moved database, the setting just
     * switched on), and the table is raised to it so another profile cannot pay them again.
     */
    private fun applyPaid(player: Player, session: Session, paid: Int?) {
        val data = session.data ?: return
        // a per-player value already known this session stays right across a profile switch
        val known = if (session.paidKnown) session.paidPlayer else 0
        if (paid == null) {
            if (session.paidKnown) {
                session.paidPlayer = maxOf(known, data.paid())
                flushPaid(player, session)
            } else {
                session.paidPlayer = data.paid()
            }
            return
        }
        session.paidKnown = true
        session.paidConfirmed = maxOf(session.paidConfirmed, paid)
        session.paidSubmitted = maxOf(session.paidSubmitted, paid)
        session.paidPlayer = maxOf(paid, data.paid(), known)
        flushPaid(player, session)
    }

    /** Tries again to read the per-player record of a player whose record could not be read. */
    private fun retryPaid(player: Player, session: Session) {
        if (!LevelSettings.snapshot.perPlayer || session.paidKnown || session.paidReading || !session.ready) {
            return
        }
        val store = plugin.store() ?: return
        val executor = plugin.dbExecutor() ?: return
        session.paidReading = true
        executor.submit("paid level", Callable {
            store.database().tx().inTransaction { tx -> store.paidLevel(tx, player.uniqueId) }
        }).whenComplete { paid: Int?, error: Throwable? ->
            plugin.scheduler.global().run {
                session.paidReading = false
                if (error != null || paid == null || sessions[player.uniqueId] !== session || !session.ready
                    || !player.isOnline || session.paidKnown) {
                    return@run
                }
                applyPaid(player, session, paid)
                // pays the levels that were held back
                commit(player, session, emptyList(), quiet = true)
            }
        }
    }

    // ---- reading ----

    // tracks already warned about since the last reload
    private val unreadableTracks = HashSet<String>()

    /** Reads a track again on the next tick (EcoCollections fires its trigger before it saves the tier). */
    fun readSoon(player: Player, track: Track) {
        val session = ready(player) ?: return
        session.pendingReads += track.id
        if (session.readScheduled) {
            return
        }
        session.readScheduled = true
        plugin.scheduler.global().runLater(1) {
            session.readScheduled = false
            if (!session.ready || sessions[player.uniqueId] !== session || !player.isOnline) {
                session.pendingReads.clear()
                return@runLater
            }
            val tracks = session.pendingReads.mapNotNull { Tracks.getByID(it) }
            session.pendingReads.clear()
            readTracks(player, session, tracks)
        }
    }

    /** Reads every value track of an online player. */
    fun readAll(player: Player, session: Session) {
        readTracks(player, session, Tracks.values().filter { !it.isCounted })
    }

    /**
     * The first number read from a track on a profile is a backfill: its tiers pay XP but run no
     * tier-up effects, and the player gets one catch-up line. That covers a first join, a reset and a
     * track added later. A track counts as backfilled only once it gave a number.
     */
    private fun readTracks(player: Player, session: Session, tracks: Collection<Track>) {
        val data = session.data ?: return
        val changes = mutableListOf<TierChange>()
        for (track in tracks) {
            if (track.isCounted) {
                continue
            }
            if (track.hasConditions && !track.conditions.areMet(player.toDispatcher(), com.willfp.libreforge.EmptyProvidedHolder)) {
                continue
            }
            val value = readValue(player, track) ?: continue
            val old = data.value(track.id)
            val backfill = !data.seen(track.id)
            data.markSeen(track.id)
            if (data.raise(track.id, value)) {
                changes += TierChange(track, track.tierOf(old), track.tierOf(value), quiet = backfill)
            }
        }
        val summary = changes.any { it.quiet && it.to > it.from }
        if (summary) {
            data.seeded(true)
        }
        // progress made before the track was first read is not progress made this season
        commit(player, session, changes, summary = summary, offSeason = changes.filter { it.quiet }.sumOf { it.xp })
    }

    /** How far the value of a track is toward going up by one, from 0 up to 1, as the plugin behind it shows it. */
    fun valueProgress(player: Player, track: Track): Double {
        val expression = track.progressExpression ?: return 0.0
        return ((read(player, expression).value ?: 0.0) / 100).coerceIn(0.0, 0.99)
    }

    /** What a track's value reads as right now: the text the placeholders gave, and its number if it is one. */
    class Reading(val text: String, val value: Double?)

    private fun read(player: Player, expression: String): Reading {
        val text = ChatColor.stripColor(PlaceholderManager.translatePlaceholders(expression, player)) ?: ""
        val plain = Numbers.parse(text)
        if (plain.isPresent) {
            return Reading(text, plain.asDouble)
        }
        val ungrouped = Numbers.ungroup(text)
        val value = if (Numbers.isArithmetic(ungrouped)) {
            runCatching { evaluateExpression(ungrouped) }.getOrNull()?.takeIf { it.isFinite() }
        } else {
            null
        }
        return Reading(text, value)
    }

    private fun readValue(player: Player, track: Track): Double? {
        val expression = track.valueExpression ?: return null
        val reading = read(player, expression)
        val value = reading.value
        // for a missing plugin, one line when the tracks load says it
        if (value == null && track.missingPlugins.isEmpty() && unreadableTracks.add(track.id)) {
            plugin.logger.warning("Track ${track.id}: its value read as '${reading.text.take(100)}' for ${player.name}, which is " +
                    "not a number, so the track does not move. Is the plugin behind $expression installed? " +
                    "(Said once per track until a reload.)")
        }
        return value
    }

    /** What /royallevels inspect shows about one track. [reason] is a key of inspect.reasons in the lang file. */
    class Inspection(val reading: Reading?, val stored: Double, val tier: Int, val reason: String)

    /** Works out why a track does or does not move, without changing anything. */
    fun inspect(player: Player, track: Track): Inspection? {
        val data = ready(player)?.data ?: return null
        val stored = data.value(track.id)
        val tier = track.tierOf(stored)
        val reading = track.valueExpression?.let { read(player, it) }
        val value = reading?.value
        val reason = when {
            tier >= track.maxTier -> "complete"
            track.hasConditions && !track.conditions.areMet(player.toDispatcher(), com.willfp.libreforge.EmptyProvidedHolder) ->
                "conditions"
            reading != null && value == null -> "not-a-number"
            value != null && value < stored -> "below-highest"
            value != null && value > stored -> "not-read-yet"
            reading != null -> "needs-more"
            countingPaused(player) -> "counting-paused"
            track.config.getSubsections("count-methods").isEmpty() -> "given-only"
            else -> "counting"
        }
        return Inspection(reading, stored, tier, reason)
    }

    // ---- counting ----

    /** Whether triggers do not count for a player right now: a disabled world, AFK, or creative mode. */
    private fun countingPaused(player: Player): Boolean =
        plugin.isDisabledIn(player.world)
                || (plugin.configYml.getBool("levels.prevent-levelling-while-afk") && AFKManager.isAfk(player))
                || player.gameMode == GameMode.CREATIVE || player.gameMode == GameMode.SPECTATOR

    /** A count method of a counted track fired. */
    fun countTrack(player: Player, track: Track, count: Double) {
        if (countingPaused(player)) {
            return
        }
        giveTrackProgress(player, track, count)
    }

    /** Adds to a counted track (count methods and the give_track_progress effect). */
    fun giveTrackProgress(player: Player, track: Track, amount: Double): Boolean {
        val session = ready(player) ?: return false
        val data = session.data ?: return false
        if (!track.isCounted || !amount.isFinite() || amount <= 0) {
            return false
        }
        if (track.hasConditions && !track.conditions.areMet(player.toDispatcher(), com.willfp.libreforge.EmptyProvidedHolder)) {
            return false
        }
        val old = data.value(track.id)
        val target = if (track.countType == CountType.HIGHEST) amount else old + amount
        if (!data.raise(track.id, target)) {
            return false
        }
        commit(player, session, listOf(TierChange(track, track.tierOf(old), track.tierOf(target))))
        return true
    }

    /** Gives bonus level XP (give_level_xp, the API, /royallevels give). */
    /** With [offSeason], the running season does not count it. */
    fun giveLevelXp(player: Player, amount: Double, multiply: Boolean = true, offSeason: Boolean = false): Boolean {
        val session = ready(player) ?: return false
        val data = session.data ?: return false
        if (!amount.isFinite() || amount <= 0) {
            return false
        }
        if (multiply && plugin.isDisabledIn(player.world)) {
            return false
        }
        if (multiply && plugin.configYml.getBool("levels.prevent-levelling-while-afk") && AFKManager.isAfk(player)) {
            return false
        }
        val event = PlayerLevelXpGainEvent(player, amount)
        Bukkit.getPluginManager().callEvent(event)
        if (event.isCancelled) {
            return false
        }
        var gained = event.amount
        if (multiply) {
            gained *= Elements.EffectLevelXpMultiplier.multiplierFor(player)
        }
        if (!gained.isFinite() || gained <= 0) {
            return false
        }
        data.bonus(data.bonus() + gained)
        commit(player, session, emptyList(), offSeason = if (offSeason) gained else 0.0)
        return true
    }

    // ---- admin ----

    fun setLevel(player: Player, level: Int): Boolean {
        val session = ready(player) ?: return false
        val data = session.data ?: return false
        val table = LevelSettings.snapshot.table
        val target = level.coerceIn(0, table.maxLevel())
        val needed = table.totalFor(target)
        if (needed.isInfinite()) {
            return false
        }
        val trackXp = trackXp(data)
        data.bonus(needed - trackXp)
        if (target < data.level()) {
            data.level(target)
        }
        commit(player, session, emptyList(), offSeason = needed - session.totalXp)
        return true
    }

    fun setTrack(player: Player, track: Track, value: Double): Boolean {
        val session = ready(player) ?: return false
        val data = session.data ?: return false
        val old = data.value(track.id)
        data.set(track.id, value)
        val change = TierChange(track, track.tierOf(old), track.tierOf(data.value(track.id)))
        commit(player, session, listOf(change), quiet = true, offSeason = change.xp)
        return true
    }

    /** Starts the player's current profile over. Read tracks are read again as on a first join. */
    fun reset(player: Player): Boolean {
        val raw = sessions[player.uniqueId]?.unreadable
        if (raw != null) {
            return resetUnreadable(player, raw)
        }
        val session = ready(player) ?: return false
        deleteRow(player.uniqueId, session.profile, results = true)
        return startOver(player, session)
    }

    private fun startOver(player: Player, session: Session): Boolean {
        val old = session.data ?: return false
        val fresh = LevelData.fresh()
        fresh.paid(old.paid()) // what already ran never runs twice
        fresh.changes(old.changes())
        session.data = fresh
        session.totalXp = 0.0
        session.nextSteps = null
        session.pendingRow = PendingRow()
        readAll(player, session)
        return true
    }

    /** Starts a profile over whose saved value could not be read, then loads it as usual. */
    private fun resetUnreadable(player: Player, raw: String, keepChanges: Boolean = false): Boolean {
        val session = sessions[player.uniqueId] ?: return false
        val key = ProfileHook.profileKey(player) ?: return false
        if (player.profile.read(DATA_KEY) != raw) {
            // on another profile by now: that one is loading, and is not the damaged one
            return false
        }
        plugin.logger.warning("Starting ${player.name}'s level on profile $key over. The value that could not be " +
                "read was: $raw")
        val fresh = LevelData.fresh()
        fresh.paid(LevelData.salvagePaid(raw))
        player.profile.write(DATA_KEY, fresh.encode())
        session.unreadable = null
        deleteRow(player.uniqueId, key, keepChanges = keepChanges)
        scheduleLoad(player, session, 1)
        return true
    }

    /** Whether the player's saved level could not be read, which only a reset repairs. */
    fun isUnreadable(player: Player): Boolean = sessions[player.uniqueId]?.unreadable != null

    /** With [results], the profile's places in ended seasons go too; with [keepChanges], what waits for it stays. */
    private fun deleteRow(uuid: UUID, key: String?, results: Boolean = false, keepChanges: Boolean = false) {
        val store = plugin.store() ?: return
        if (key == null) {
            return
        }
        plugin.dbExecutor()?.submit("reset profile") {
            store.database().tx().inTransaction { tx ->
                if (keepChanges) store.deleteLine(tx, uuid, key) else store.deleteProfile(tx, uuid, key)
                if (results) {
                    store.deleteResults(tx, uuid, key)
                }
            }
            Boards.markChanged()
        }
    }

    /**
     * Reads every value track again. With [lower], a level above what the XP is worth comes down too, which
     * keep-level-on-xp-loss otherwise prevents: the repair after a config mistake raised levels.
     */
    fun recalc(player: Player, lower: Boolean = false): Boolean {
        val session = ready(player) ?: return false
        readAll(player, session)
        val data = session.data ?: return false
        if (lower && data.level() > LevelSettings.snapshot.table.progress(session.totalXp).level()) {
            data.level(LevelSettings.snapshot.table.progress(session.totalXp).level())
            commit(player, session, emptyList(), quiet = true)
        }
        return true
    }

    // ---- the heart ----

    class TierChange(val track: Track, val from: Int, val to: Int, val quiet: Boolean = false) {
        /** The level XP between the two tiers. */
        val xp: Double
            get() = track.ladder.xpAt(to) - track.ladder.xpAt(from)
    }

    private fun applyRewards(session: Session, level: Int) {
        session.rewardLevels = LevelSettings.rewardLevels(level)
        session.rewardsFor = level
    }

    private fun trackXp(data: LevelData): Double {
        var total = 0.0
        for (track in Tracks.values()) {
            total += track.ladder.xpAt(track.tierOf(data.value(track.id)))
        }
        return total
    }

    private fun totalXp(data: LevelData): Double = trackXp(data) + data.bonus()

    /**
     * Saves a change and runs everything it causes. [quiet] skips tier-up effects (the first-join
     * backfill, admin changes); [summary] sends the one catch-up message instead of one per level.
     *
     * [offSeason] is the part of the XP change that a running season must not count.
     *
     * State is worked out and saved first; effects run after, so an effect that gives more XP (and
     * calls back in here) sees a finished state.
     */
    private fun commit(player: Player, session: Session, changes: List<TierChange>, quiet: Boolean = false,
                       summary: Boolean = false, offSeason: Double = 0.0) {
        val data = session.data ?: return
        var skipEffects = false
        if (commitDepth >= MAX_COMMIT_DEPTH) {
            plugin.logger.warning("Level XP for ${player.name} given from inside $MAX_COMMIT_DEPTH nested level-up " +
                    "or tier-up effects was saved without running more effects (an effect loop in the config?).")
            skipEffects = true
        }
        if (ProfileHook.profileKey(player) != session.profile) {
            // the profile changed under us: never write one profile's level into another
            profileChanged(player)
            return
        }
        val settings = LevelSettings.snapshot
        val oldTotal = session.totalXp
        val newTotal = totalXp(data)
        // saved together with the XP itself, so a crash before the next leaderboard write cannot lose it
        data.addOffSeason(if (Seasons.noneRunning) newTotal - oldTotal else offSeason)
        val computed = settings.table.progress(newTotal).level()
        val oldLevel = data.level()
        val newLevel = if (settings.keepLevel) maxOf(oldLevel, computed) else computed
        data.level(newLevel)

        // Levels whose level-up effects have not run yet. Usually the new levels; it also takes in levels
        // held back while the per-player record could not be read or level-up-effects did not load.
        val canPay = !settings.levelUpEffectsBroken && (!settings.perPlayer || session.paidKnown)
        val plan = PayPlan.of(newLevel, data.paid(), session.paidPlayer, settings.perPlayer, canPay)
        data.paid(plan.profilePaid())
        if (plan.playerPaid() > session.paidPlayer) {
            session.paidPlayer = plan.playerPaid()
            flushPaid(player, session)
        }

        data.total(newTotal)
        if (session.pendingRow.written) {
            data.oldLevelNoted()
        }
        val encoded = data.encode()
        if (encoded != session.lastEncoded || newTotal != session.totalXp) {
            player.profile.write(DATA_KEY, encoded)
            session.lastEncoded = encoded
            session.rowDirty = true
        }
        session.totalXp = newTotal

        // against the level the rewards are for, not oldLevel: a set or reset changes that before it gets here
        if (newLevel != session.rewardsFor) {
            applyRewards(session, newLevel)
            player.toDispatcher().updateHolders()
        }

        val catchUp = summary || newLevel - oldLevel > 1
        if (skipEffects) {
            return
        }
        commitDepth++
        try {
            runCommitEffects(player, session, changes, quiet, summary, catchUp, oldLevel, newLevel, plan, oldTotal, newTotal)
        } finally {
            commitDepth--
        }
    }

    private fun runCommitEffects(player: Player, session: Session, changes: List<TierChange>, quiet: Boolean,
                                 summary: Boolean, catchUp: Boolean, oldLevel: Int, newLevel: Int, plan: PayPlan,
                                 oldTotal: Double, newTotal: Double) {
        // ---- effects, after the state is saved ----
        if (!quiet) {
            for (change in changes) {
                if (change.quiet) {
                    continue
                }
                for (tier in (change.from + 1)..change.to) {
                    tierUp(player, change.track, tier)
                }
            }
        }

        // levels reached earlier whose effects were held back
        if (plan.paysAnything()) {
            for (level in plan.firstToPay()..minOf(oldLevel, plan.lastToPay())) {
                runLevelUpEffects(player, level)
            }
        }
        if (newLevel > oldLevel) {
            for (level in (oldLevel + 1)..newLevel) {
                Bukkit.getPluginManager().callEvent(PlayerLevelUpEvent(player, level, catchUp))
                val data2 = TriggerData(player = player, location = player.location, value = level.toDouble())
                Elements.TriggerLevelUpOverall.dispatch(player.toDispatcher(), data2)
                if (plan.pays(level)) {
                    runLevelUpEffects(player, level)
                }
            }
            if (catchUp) {
                sendCatchUp(player, oldLevel, newLevel)
            } else {
                sendLevelUp(player, newLevel)
            }
        }

        val gained = newTotal - oldTotal
        if (gained > 0 && !summary) {
            if (!dispatchingGain) {
                dispatchingGain = true
                try {
                    Elements.TriggerGainLevelXp.dispatch(
                        player.toDispatcher(),
                        TriggerData(player = player, location = player.location, value = gained)
                    )
                } finally {
                    dispatchingGain = false
                }
            }
            sendGain(player, session, gained)
        }
    }

    private fun tierUp(player: Player, track: Track, tier: Int) {
        Bukkit.getPluginManager().callEvent(PlayerTrackTierUpEvent(player, track.id, tier))
        val triggerData = TriggerData(player = player, location = player.location, value = tier.toDouble(), text = track.id)
        Elements.TriggerTierUpTrack.dispatch(player.toDispatcher(), triggerData)
        val tierXp = track.ladder.xpOf(tier)
        for (chain in listOf(track.allTierRewards, track.tierRewards[tier])) {
            runChain(player, Elements.TriggerTierUpTrack, chain ?: continue, triggerData, listOf(
                NamedValue("tier", tier),
                NamedValue("tier_numeral", tier.toNumeral()),
                NamedValue("previous_tier", tier - 1),
                NamedValue("tier_xp", tierXp.pretty())
            ))
        }
        if (tier == track.maxTier) {
            track.completionEffects?.let { chain ->
                runChain(player, Elements.TriggerTierUpTrack, chain, triggerData, listOf(NamedValue("tier", tier)))
            }
        }
    }

    private fun runLevelUpEffects(player: Player, level: Int) {
        val effects = LevelSettings.snapshot.levelUpEffects.filter { it.runsAt(level) }
        if (effects.isEmpty()) {
            return
        }
        val values = mutableListOf(
            NamedValue("level", level),
            NamedValue("level_numeral", level.toNumeral()),
            NamedValue("previous_level", level - 1),
            NamedValue("previous_level_numeral", (level - 1).toNumeral())
        )
        for ((key, value) in LevelSettings.placeholderValues(level)) {
            values += NamedValue(key, value)
        }
        for (effect in effects) {
            runChain(player, Elements.TriggerLevelUpOverall, effect.chain,
                TriggerData(player = player, location = player.location, value = level.toDouble()), values)
        }
    }

    /** Runs one entry of season-rewards for a player who finished in [position]. */
    fun runSeasonReward(player: Player, chain: Chain, position: Int, values: List<NamedValue>) {
        runChain(player, Elements.TriggerLevelUpOverall, chain,
            TriggerData(player = player, location = player.location, value = position.toDouble()), values)
    }

    private fun runChain(player: Player, trigger: Trigger, chain: Chain, data: TriggerData, values: List<NamedValue>) {
        val dispatched = DispatchedTrigger(player.toDispatcher(), trigger, data)
        dispatched.addPlaceholders(values)
        try {
            chain.trigger(dispatched)
        } catch (e: Exception) {
            plugin.logger.warning("An effect failed for ${player.name}: ${e.message}")
        }
    }

    /**
     * Sends the per-player paid record to the database when it rose past what was sent. Writes only raise
     * the stored value and run in order on one thread, so a newer value is sent without waiting for the
     * last one; a failed write is sent again on the next call (quit, shutdown, every leaderboard tick).
     */
    private fun flushPaid(player: Player, session: Session) {
        if (!session.paidKnown) {
            return
        }
        if (session.paidRetry) {
            session.paidRetry = false
            session.paidSubmitted = session.paidConfirmed
        }
        if (session.paidPlayer <= session.paidSubmitted) {
            return
        }
        val store = plugin.store() ?: return
        val executor = plugin.dbExecutor() ?: return
        val level = session.paidPlayer
        val uuid = player.uniqueId
        session.paidSubmitted = level
        executor.submit("paid level", Callable {
            store.database().tx().inTransaction { tx -> store.raisePaidLevel(tx, uuid, level) }
            true
        }).whenComplete { _: Boolean?, error: Throwable? ->
            // on the database thread
            if (error == null) {
                session.paidConfirmed = maxOf(session.paidConfirmed, level)
            } else {
                session.paidRetry = true
            }
        }
    }

    // ---- messages ----

    /** Fills %rewards% and the level placeholders into lines, for messages and the level road. */
    fun levelLines(lines: List<String>, player: Player, level: Int): List<String> {
        val values = LevelSettings.placeholderValues(level)
        val rewardLevels = LevelSettings.rewardLevels(level)
        fun String.fill(): String {
            var out = this
            for ((key, value) in values) {
                out = out.replace("%$key%", value)
            }
            for ((id, rewardLevel) in rewardLevels) {
                Rewards.getByID(id)?.let { out = it.addPlaceholdersInto(out, rewardLevel, player) }
            }
            return out
                .replace("%level_numeral%", level.toNumeral())
                .replace("%previous_level%", (level - 1).toString())
                .replace("%level%", level.toString())
        }
        return lines.flatMap { line ->
            if (line.contains("%rewards%")) {
                val margin = " ".repeat(line.length - line.trimStart().length)
                LevelSettings.rewardMessages(level).map { margin + it }
            } else {
                listOf(line)
            }
        }.map { it.fill().formatEco(placeholderContext(player = player)) }
    }

    private fun sendLevelUp(player: Player, level: Int) {
        val config = plugin.configYml
        if (config.getBool("levels.level-up.message.enabled")) {
            levelLines(config.getStrings("levels.level-up.message.message"), player, level).forEach(player::sendMessage)
        }
        if (config.getBool("levels.level-up.title.enabled")) {
            val lines = levelLines(listOf(config.getString("levels.level-up.title.title"),
                config.getString("levels.level-up.title.subtitle")), player, level)
            player.showTitle(Title.title(lines[0].toComponent(), lines[1].toComponent(), Title.Times.times(
                Duration.ofMillis((config.getDouble("levels.level-up.title.fade-in") * 1000).toLong()),
                Duration.ofMillis((config.getDouble("levels.level-up.title.stay") * 1000).toLong()),
                Duration.ofMillis((config.getDouble("levels.level-up.title.fade-out") * 1000).toLong())
            )))
        }
        playLevelUpSound(player)
    }

    private fun sendCatchUp(player: Player, from: Int, to: Int) {
        val config = plugin.configYml
        if (config.getBool("levels.level-up.message.enabled")) {
            config.getStrings("levels.level-up.message.catch-up-message").forEach {
                player.sendMessage(it.replace("%previous_level%", from.toString()).replace("%level%", to.toString())
                    .formatEco(placeholderContext(player = player)))
            }
        }
        playLevelUpSound(player)
    }

    private fun playLevelUpSound(player: Player) {
        if (plugin.configYml.getBool("levels.level-up.sound.enabled")) {
            PlayableSound.create(plugin.configYml.getSubsection("levels.level-up.sound"))?.playTo(player)
        }
    }

    private fun sendGain(player: Player, session: Session, gained: Double) {
        val config = plugin.configYml
        if (config.getBool("levels.gain-xp.action-bar.enabled")) {
            val progress = displayProgress(session)
            val text = config.getString("levels.gain-xp.action-bar.message")
                .replace("%gained_xp%", gained.pretty())
                .replace("%current_xp%", progress.first.pretty())
                .replace("%required_xp%", progress.second.pretty())
                .replace("%level%", (session.data?.level() ?: 0).toString())
                .formatEco(placeholderContext(player = player))
            player.sendActionBar(text.toComponent())
        }
        if (config.getBool("levels.gain-xp.sound.enabled")) {
            PlayableSound.create(config.getSubsection("levels.gain-xp.sound"))?.playTo(player)
        }
    }

    // ---- reads for placeholders, menus and other plugins ----

    fun level(player: Player): Int = ready(player)?.data?.level() ?: 0

    fun totalXp(player: Player): Double = ready(player)?.totalXp ?: 0.0

    fun bonusXp(player: Player): Double = ready(player)?.data?.bonus() ?: 0.0

    fun isLoaded(player: Player): Boolean = ready(player) != null

    /** XP into the current level and the XP the next one costs. */
    fun displayProgress(player: Player): Pair<Double, Double> {
        val session = ready(player) ?: return 0.0 to LevelSettings.snapshot.table.costOf(1)
        return displayProgress(session)
    }

    private fun displayProgress(session: Session): Pair<Double, Double> {
        val level = session.data?.level() ?: 0
        val table = LevelSettings.snapshot.table
        val base = table.totalFor(level)
        val next = table.totalFor(level + 1)
        val current = if (base.isInfinite()) 0.0 else (session.totalXp - base).coerceAtLeast(0.0)
        val required = if (next.isInfinite() || base.isInfinite()) Double.POSITIVE_INFINITY else next - base
        return current to required
    }

    fun trackValue(player: Player, track: Track): Double = ready(player)?.data?.value(track.id) ?: 0.0

    fun rewardLevel(player: Player, rewardId: String): Int = ready(player)?.rewardLevels?.get(rewardId) ?: 0

    fun rewardLevels(player: Player): Map<String, Int> = ready(player)?.rewardLevels ?: emptyMap()

    /** The level of an offline player with the waiting changes counted in, or null when they have none. Any thread. */
    fun stored(player: UUID): CompletableFuture<StoredLevel?> {
        val store = plugin.store()
        val executor = plugin.dbExecutor()
        if (store == null || executor == null) {
            return CompletableFuture.failedFuture(IllegalStateException("the database is not open"))
        }
        return executor.submit("offline level", Callable {
            store.database().tx().inTransaction { tx -> store.find(tx, player) }?.let(::counted)
        })
    }

    fun counted(stored: StoredLevel): StoredLevel =
        stored.withWaiting(LevelSettings.snapshot.table, LevelSettings.snapshot.keepLevel)

    object ApiBackend : RoyalLevelsApi.Backend {
        override fun storedLevel(player: UUID): CompletableFuture<Int> {
            val live = level(player)
            return if (live >= 0) CompletableFuture.completedFuture(live)
            else stored(player).thenApply(Function { it?.level() ?: -1 })
        }

        override fun storedTotalXp(player: UUID): CompletableFuture<Double> {
            val live = totalXp(player)
            return if (live >= 0) CompletableFuture.completedFuture(live)
            else stored(player).thenApply(Function { it?.totalXp() ?: -1.0 })
        }

        override fun level(player: UUID): Int {
            val online = Bukkit.getPlayer(player) ?: return -1
            return ready(online)?.data?.level() ?: -1
        }

        override fun totalXp(player: UUID): Double {
            val online = Bukkit.getPlayer(player) ?: return -1.0
            return ready(online)?.totalXp ?: -1.0
        }

        override fun profile(player: UUID): UUID? {
            val online = Bukkit.getPlayer(player) ?: return null
            return ready(online)?.profile?.takeIf { it != ProfileHook.DEFAULT }?.let(UUID::fromString)
        }

        override fun trackTier(player: UUID, track: String): Int {
            val online = Bukkit.getPlayer(player) ?: return -1
            val session = ready(online) ?: return -1
            val t = Tracks.getByID(track) ?: return -1
            return t.tierOf(session.data?.value(t.id) ?: 0.0)
        }

        override fun giveLevelXp(player: UUID, amount: Double): Boolean {
            val online = Bukkit.getPlayer(player) ?: return false
            return giveLevelXp(online, amount)
        }
    }

    // ---- lifecycle ----

    /** After a reload: config changes take effect for everyone online at once. */
    fun onReload() {
        unreadableTracks.clear()
        var raised = 0
        var most = 0
        for (player in Bukkit.getOnlinePlayers()) {
            val session = sessions[player.uniqueId]
            if (session == null) {
                // the plugin was enabled with players online
                val fresh = Session(player.uniqueId)
                sessions[player.uniqueId] = fresh
                scheduleLoad(player, fresh, 1)
                continue
            }
            // the reload cancelled every task that was waiting, so nothing would ever clear these
            session.readScheduled = false
            session.pendingReads.clear()
            session.paidReading = false
            if (!session.ready) {
                scheduleLoad(player, session, JOIN_DELAY_TICKS)
                continue
            }
            val data = session.data
            if (data != null) {
                val before = data.level()
                val total = totalXp(data)
                data.addOffSeason(total - session.totalXp)
                session.totalXp = total
                val gained = LevelSettings.snapshot.table.progress(total).level() - before
                if (gained > 0) {
                    raised++
                    most = maxOf(most, gained)
                }
                applyRewards(session, before)
                readAll(player, session)
                player.toDispatcher().updateHolders()
                retryPaid(player, session)
            }
        }
        if (raised > 0) {
            plugin.logger.warning("This reload raised the level of $raised online player(s), by up to $most level(s), " +
                    "because the XP curve or tier XP changed. If that was a mistake, correct the file, reload, and run " +
                    "/royallevels recalc all --lower.")
        }
    }

    fun startTasks() {
        // profile switches on a RoyalSkyblock without the switch event, and leaderboard rows
        plugin.scheduler.global().runTimer(40, 40) {
            for (player in Bukkit.getOnlinePlayers()) {
                val session = sessions[player.uniqueId] ?: continue
                if (session.ready && ProfileHook.profileKey(player) != session.profile) {
                    profileChanged(player)
                }
            }
        }
        val interval = plugin.configYml.getInt("levels.read-interval").coerceAtLeast(10) * 20L
        plugin.scheduler.global().runTimer(interval, interval) {
            // spread over a second so a full server is not read in one tick
            Bukkit.getOnlinePlayers().forEachIndexed { index, player ->
                plugin.scheduler.global().runLater((index % 20).toLong() + 1) {
                    val session = ready(player) ?: return@runLater
                    if (player.isOnline) {
                        readAll(player, session)
                    }
                }
            }
        }
        // leaderboard rows: written when they changed, then the boards re-sort from the table
        val boardInterval = plugin.configYml.getInt("leaderboard.update-interval").coerceAtLeast(5) * 20L
        plugin.scheduler.global().runTimer(boardInterval, boardInterval) {
            for (player in Bukkit.getOnlinePlayers()) {
                val session = sessions[player.uniqueId] ?: continue
                flushRow(player, session)
                flushPaid(player, session)
                retryPaid(player, session)
            }
            retryOwed()
            findChanges()
            Seasons.keepUp()
            // queued behind the writes, so the boards re-read once they are in
            plugin.dbExecutor()?.submit("refresh leaderboards") { Boards.refreshIfChanged() }
        }
    }

    /** Queues every online player's leaderboard row now (before a season starts or ends). */
    fun flushAll() {
        for (player in Bukkit.getOnlinePlayers()) {
            val session = sessions[player.uniqueId] ?: continue
            flushRow(player, session)
        }
    }

    fun shutdown() {
        for (player in Bukkit.getOnlinePlayers()) {
            val session = sessions[player.uniqueId] ?: continue
            flushRow(player, session)
            flushPaid(player, session)
        }
        sessions.clear()
    }

    private fun flushRow(player: Player, session: Session) {
        val pending = session.pendingRow
        if (pending.retry) {
            pending.retry = false
            session.rowDirty = true
        }
        if (!session.rowDirty || !session.ready || session.coopLeft) {
            return
        }
        session.rowDirty = false
        val store = plugin.store() ?: return
        val data = session.data!!
        val row = ProfileRow(player.uniqueId, session.profile!!, player.name, session.ironman,
            data.level(), session.totalXp, data.offSeason(), data.ledger(), data.oldLevel())
        plugin.dbExecutor()?.submit("save profile", Callable {
            store.database().tx().inTransaction { tx -> store.saveProfile(tx, row) }
            Boards.markChanged()
            pending.written = true
            true
        })?.whenComplete { _: Boolean?, error: Throwable? ->
            if (error != null) {
                // on the database thread: tried again with the next leaderboard tick
                pending.retry = true
            }
        }
    }
}
