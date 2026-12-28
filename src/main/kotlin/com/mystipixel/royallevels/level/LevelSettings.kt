package com.mystipixel.royallevels.level

import com.mystipixel.royallevels.NumberInjectable
import com.mystipixel.royallevels.core.Curve
import com.mystipixel.royallevels.core.LevelTable
import com.mystipixel.royallevels.core.PayPlan
import com.mystipixel.royallevels.core.RewardSchedule
import com.mystipixel.royallevels.plugin
import com.mystipixel.royallevels.rewards.Rewards
import com.mystipixel.royallevels.tracks.Tracks
import com.willfp.eco.core.placeholder.context.placeholderContext
import com.willfp.eco.core.progression.LevelCurves
import com.willfp.eco.util.evaluateExpression
import com.willfp.eco.util.toNiceString
import com.willfp.libreforge.ViolationContext
import com.willfp.libreforge.effects.Chain
import com.willfp.libreforge.effects.Effects
import com.willfp.libreforge.effects.executors.impl.NormalExecutorFactory
import java.util.TreeMap

/**
 * The level itself, read from config.yml the way an EcoSkills skill file is read: the curve, rewards,
 * level-up effects, placeholders, reward messages and prefixes.
 */
object LevelSettings {

    class Snapshot(
        val table: LevelTable,
        val keepLevel: Boolean,
        val rewards: List<RewardSchedule>,
        val levelUpEffects: List<LevelUpEffect>,
        /** An entry of level-up-effects did not compile and there was no good version to keep. */
        val levelUpEffectsBroken: Boolean,
        val perPlayer: Boolean,
        val placeholders: List<Pair<String, String>>,
        val rewardMessages: TreeMap<Int, List<String>>,
        val prefixes: TreeMap<Int, String>
    )

    /**
     * One entry of level-up-effects. [every] is the entry's `every:` argument, read as "on every n-th
     * level" (levels n, 2n, 3n...). libreforge's own `every` counts triggers in memory since the last
     * restart or reload, so RoyalLevels takes the argument out and decides it from the level instead.
     */
    class LevelUpEffect(val chain: Chain, val every: Int?) {
        fun runsAt(level: Int): Boolean = PayPlan.everyMatches(every, level)
    }

    @Volatile
    private var current: Snapshot? = null

    val snapshot: Snapshot
        get() = current ?: throw IllegalStateException("RoyalLevels settings are not loaded yet")

    fun isLoaded() = current != null

    /** The tracks the console already named as standing still for want of a plugin. */
    private var saidWaiting: List<String> = emptyList()

    /** The next reload names them again. */
    fun sayAgain() {
        saidWaiting = emptyList()
    }

    /** Re-reads config.yml. If it has no usable curve (a broken file reads as empty), the last good settings stay. */
    fun reload() {
        val config = plugin.configYml
        val requirements = config.getDoublesOrNull("xp-requirements")
        // the list wins: eco puts a removed xp-formula back into config.yml, so it is there either way
        val formula = if (requirements.isNullOrEmpty()) config.getStringOrNull("xp-formula") else null
        if (formula == null && requirements.isNullOrEmpty()) {
            if (current != null) {
                plugin.logger.severe("config.yml has neither xp-formula nor xp-requirements (is the file " +
                        "broken?); keeping the last good settings.")
                return
            }
            plugin.logger.severe("config.yml has neither xp-formula nor xp-requirements; using xp-formula: 100.")
        }

        val parsed = LevelCurves.parse(
            formula ?: if (requirements.isNullOrEmpty()) "100" else null,
            requirements,
            config.getIntOrNull("max-level"),
            // Levels start at 0, as in EcoSkills: requirements[0] is the cost of level 1.
            startLevel = 0,
            freeFirstLevel = false
        ) { expression, level ->
            evaluateExpression(expression, placeholderContext(injectable = NumberInjectable("level" to level)))
        }
        for (problem in parsed.problems) {
            plugin.logger.warning("config.yml: ${problem.path} - ${problem.message}")
        }
        val curve = parsed.curve
        val table = LevelTable(object : Curve {
            override fun xpToReach(level: Int) = curve.xpToReach(level)
            override fun maxLevel() = curve.maxLevel
        })

        val rewards = config.getSubsections("rewards").mapNotNull {
            val id = it.getString("reward")
            if (Rewards.getByID(id) == null) {
                plugin.logger.warning("config.yml: rewards lists '$id', which is not a file in the rewards folder")
                return@mapNotNull null
            }
            RewardSchedule(
                id,
                it.getInt("levels"),
                it.getIntOrNull("start-level"),
                it.getIntOrNull("end-level"),
                it.getIntOrNull("every"),
                it.getIntsOrNull("level-list")
            )
        }

        val (levelUpEffects, levelUpBroken) = compileLevelUpEffects(config.getSubsections("level-up-effects"))

        val placeholders = config.getSubsection("placeholders").getKeys(false).map { key ->
            key to config.getString("placeholders.$key")
        }

        val messages = TreeMap<Int, List<String>>()
        for (key in config.getSubsection("reward-messages").getKeys(false)) {
            val level = key.toIntOrNull() ?: continue
            messages[level] = config.getStrings("reward-messages.$key")
        }

        val prefixes = TreeMap<Int, String>()
        for (key in config.getSubsection("prefixes").getKeys(false)) {
            val level = key.toIntOrNull() ?: continue
            prefixes[level] = config.getString("prefixes.$key")
        }

        current = Snapshot(
            table,
            config.getBoolOrNull("keep-level-on-xp-loss") ?: true,
            rewards,
            levelUpEffects,
            levelUpBroken,
            config.getBoolOrNull("level-up-effects-per-player") ?: true,
            placeholders,
            messages,
            prefixes
        )

        val trackXp = Tracks.values().sumOf { it.ladder.totalXp() }
        val waiting = Tracks.values().filter { it.missingPlugins.isNotEmpty() }.sortedBy { it.id }
        // eco loads the config twice at a start
        if (waiting.isNotEmpty() && waiting.map { it.id } != saidWaiting) {
            plugin.logger.info("These tracks do not move because a plugin they read is not installed: " +
                    waiting.joinToString(", ") { "${it.id} (${it.missingPlugins.joinToString(", ")})" })
        }
        saidWaiting = waiting.map { it.id }
        plugin.logger.info("Loaded ${Tracks.values().size} tracks worth ${trackXp.toNiceString()} level XP " +
                "(level ${table.progress(trackXp).level()} when everything is done).")
    }

    /**
     * Compiles level-up-effects one entry at a time. If an entry does not compile (a typo), the last good
     * list stays, so nobody is marked paid for a level whose reward was missing. With no good list to
     * keep, the good entries are used and paying is held back until the file is fixed.
     */
    private fun compileLevelUpEffects(entries: List<com.willfp.eco.core.config.interfaces.Config>):
            Pair<List<LevelUpEffect>, Boolean> {
        val compiled = mutableListOf<LevelUpEffect>()
        var failed = false
        entries.forEachIndexed { index, original ->
            // compiled from a copy, so the loaded config.yml keeps its every:
            val entry = original.clone()
            val every = entry.getIntOrNull("args.every")
            if (entry.has("args.every") && (every == null || every < 1)) {
                plugin.logger.warning("config.yml level-up-effects entry ${index + 1}: every must be a whole number " +
                        "of levels, 1 or more; it is ignored.")
            }
            entry.set("args.every", null)
            val chain = Effects.compileChain(
                listOf(entry),
                NormalExecutorFactory.create(),
                ViolationContext(plugin, "config.yml level-up-effects")
            )
            if (chain == null || chain.isEmpty()) {
                failed = true
                plugin.logger.severe("config.yml level-up-effects entry ${index + 1} (${entry.getString("id")}) " +
                        "did not load (see above).")
            } else {
                compiled += LevelUpEffect(chain, every?.takeIf { it >= 1 })
            }
        }
        if (!failed) {
            return compiled to false
        }
        val old = current
        if (old != null && !old.levelUpEffectsBroken) {
            plugin.logger.severe("Keeping the last good level-up-effects until config.yml is fixed.")
            return old.levelUpEffects to false
        }
        plugin.logger.severe("Level-up effects are held back (not lost) until config.yml is fixed and reloaded.")
        return compiled to true
    }

    /** The custom placeholders of config.yml, worked out for a level. */
    fun placeholderValues(level: Int): Map<String, String> {
        val context = placeholderContext(injectable = NumberInjectable("level" to level))
        return snapshot.placeholders.associate { (key, expression) ->
            key to (runCatching { evaluateExpression(expression, context) }.getOrDefault(0.0)).toNiceString()
        }
    }

    /** reward-messages for a level: the highest configured level at or below it. */
    fun rewardMessages(level: Int): List<String> {
        val entry = snapshot.rewardMessages.floorEntry(level) ?: snapshot.rewardMessages.firstEntry() ?: return emptyList()
        return entry.value
    }

    fun prefix(level: Int): String {
        val entry = snapshot.prefixes.floorEntry(level) ?: return ""
        return entry.value.replace("%level%", level.toString())
    }

    /** Each reward's level at a player level. */
    fun rewardLevels(level: Int): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (schedule in snapshot.rewards) {
            val amount = schedule.cumulative(level)
            if (amount > 0) {
                out.merge(schedule.reward(), amount, Int::plus)
            }
        }
        return out
    }

    /**
     * What finishing every track reaches, plus the level after it, within the max level. A player can be past
     * it through bonus XP; the level road then goes on for them (see Menus.openLevelRoad).
     */
    fun displayMaxLevel(): Int {
        val table = snapshot.table
        val everything = Tracks.values().sumOf { it.ladder.totalXp() }
        val reach = table.progress(everything).level() + 1
        return reach.coerceIn(1, table.maxLevel().coerceAtLeast(1))
    }
}
