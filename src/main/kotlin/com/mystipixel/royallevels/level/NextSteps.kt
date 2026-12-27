package com.mystipixel.royallevels.level

import com.mystipixel.royallevels.core.NextStep
import com.mystipixel.royallevels.plugin
import com.mystipixel.royallevels.pretty
import com.mystipixel.royallevels.tracks.Track
import com.mystipixel.royallevels.tracks.Tracks
import com.willfp.eco.core.placeholder.PlayerPlaceholder
import com.willfp.libreforge.EmptyProvidedHolder
import com.willfp.libreforge.toDispatcher
import org.bukkit.Bukkit
import org.bukkit.entity.Player

/** The tracks a player is closest to a new tier on, for the main menu and the %royallevels_next_...% placeholders. */
object NextSteps {

    const val MOST = 10

    // a scoreboard asks for several of these every few ticks, and working them out reads every track
    private const val KEEP_MILLIS = 5000L

    class Step(val track: Track, private val step: NextStep) {
        /** %tier% is the tier being worked on, and %tier_xp% what it pays. */
        fun fill(line: String): String = line
            .replace("%track%", track.name)
            .replace("%tier%", step.tier().toString())
            .replace("%max_tier%", step.maxTier().toString())
            .replace("%percent%", percent)
            .replace("%tier_xp%", xp)

        val tier: String get() = step.tier().toString()
        val percent: String get() = (step.done() * 100).toInt().toString()
        val xp: String get() = track.ladder.xpOf(step.tier()).pretty()
    }

    /** Any thread. The closest first, at most [MOST]. Empty while their level is loading and when everything is complete. */
    fun of(player: Player): List<Step> {
        val session = LevelService.session(player)?.takeIf { it.ready } ?: return emptyList()
        val now = System.currentTimeMillis()
        session.nextSteps?.let { (at, steps) ->
            if (now - at < KEEP_MILLIS) {
                return steps
            }
        }
        if (!Bukkit.isPrimaryThread()) {
            // conditions can only be checked on the main thread: answer with the last list and have a new one made
            if (now - session.nextStepsAsked >= KEEP_MILLIS) {
                session.nextStepsAsked = now
                plugin.scheduler.global().run { of(player) }
            }
            return session.nextSteps?.second ?: emptyList()
        }
        val found = Tracks.values().mapNotNull { track ->
            val value = LevelService.trackValue(player, track)
            if (!shown(player, track, value) || track.tierOf(value) >= track.maxTier) {
                return@mapNotNull null
            }
            NextStep.of(track.id, track.ladder, value, LevelService.valueProgress(player, track))
        }
        val steps = found.sortedWith(NextStep.CLOSEST).take(MOST).mapNotNull { step ->
            Tracks.getByID(step.track())?.let { Step(it, step) }
        }
        session.nextSteps = now to steps
        return steps
    }

    /**
     * Whether an empty list means that the player is done. It does not while their level is loading, when a track only
     * waits for its conditions, or when no track can move at all. Tracks of plugins that are not there don't count.
     */
    fun everythingDone(player: Player): Boolean {
        if (LevelService.session(player)?.ready != true) {
            return false
        }
        val tracks = Tracks.values().filter { track ->
            track.group?.hidden == false && track.missingPlugins.isEmpty()
                    && !(track.hideBeforeTier1 && track.tierOf(LevelService.trackValue(player, track)) == 0)
        }
        return tracks.isNotEmpty() && tracks.all { it.tierOf(LevelService.trackValue(player, it)) >= it.maxTier }
    }

    /** Not a track the menu does not show either, or one that cannot move right now. */
    private fun shown(player: Player, track: Track, value: Double): Boolean {
        val group = track.group
        if (group == null || group.hidden || track.missingPlugins.isNotEmpty() || (track.hideBeforeTier1 && track.tierOf(value) == 0)) {
            return false
        }
        return !track.hasConditions || track.conditions.areMet(player.toDispatcher(), EmptyProvidedHolder)
    }

    fun line(step: Step): String = step.fill(plugin.configYml.getString("gui.next-steps.line"))

    fun registerPlaceholders() {
        for (place in 1..MOST) {
            fun register(suffix: String, text: (Step) -> String) {
                PlayerPlaceholder(plugin, "next_$place$suffix") { player ->
                    of(player).getOrNull(place - 1)?.let(text) ?: ""
                }.register()
            }
            register("") { line(it) }
            register("_name") { it.track.name }
            register("_tier") { it.tier }
            register("_percent") { it.percent }
            register("_xp") { it.xp }
        }
    }
}
