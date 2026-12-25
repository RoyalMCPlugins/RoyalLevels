package com.mystipixel.royallevels.tracks

import com.mystipixel.royallevels.NumberInjectable
import com.mystipixel.royallevels.core.NextStep
import com.mystipixel.royallevels.core.PlaceholderPlugins
import com.mystipixel.royallevels.core.TierLadder
import com.mystipixel.royallevels.groups.Group
import com.mystipixel.royallevels.groups.Groups
import com.mystipixel.royallevels.level.LevelService
import com.mystipixel.royallevels.plugin
import com.mystipixel.royallevels.pretty
import com.willfp.eco.core.config.TransientConfig
import com.willfp.eco.core.config.interfaces.Config
import com.willfp.eco.core.items.Items
import com.willfp.eco.core.items.TestableItem
import com.willfp.eco.core.placeholder.PlayerPlaceholder
import com.willfp.eco.core.placeholder.PlayerlessPlaceholder
import com.willfp.eco.core.placeholder.context.placeholderContext
import com.willfp.eco.core.registry.KRegistrable
import com.willfp.eco.util.evaluateExpression
import com.willfp.eco.util.toNumeral
import com.willfp.libreforge.ViolationContext
import com.willfp.libreforge.conditions.ConditionList
import com.willfp.libreforge.conditions.Conditions
import com.willfp.libreforge.counters.Accumulator
import com.willfp.libreforge.triggers.DispatchedTrigger
import com.willfp.libreforge.counters.Counter
import com.willfp.libreforge.counters.Counters
import com.willfp.libreforge.effects.Chain
import com.willfp.libreforge.effects.Effects
import com.willfp.libreforge.effects.executors.impl.NormalExecutorFactory
import com.willfp.libreforge.triggers.Triggers
import org.bukkit.Bukkit
import org.bukkit.entity.Player

/** How a counted track adds up its counts. */
enum class CountType {
    /** Every count is added on. */
    TOTAL,

    /** The highest single count is kept, for triggers whose value already is a tier or level. */
    HIGHEST
}

/**
 * A track from tracks/<id>.yml: one number watched for a player, split into tiers that each pay level
 * XP once. The file is an EcoCollections collection with `value`, `update-triggers` and `tier-xp` added.
 */
class Track(
    override val id: String,
    val config: Config
) : KRegistrable {
    val name: String = config.getFormattedString("name")

    val groupId: String = config.getString("group")

    val group: Group?
        get() = Groups.getByID(groupId)

    val hideBeforeTier1: Boolean = config.getBool("hide-before-tier-1")

    val descriptionLines: List<String> = config.getStrings("description")

    val icon: TestableItem = Items.lookup(config.getString("gui.icon"))

    val hasPosition: Boolean = config.has("gui.position.row") && config.has("gui.position.column")
    val guiRow: Int = config.getInt("gui.position.row")
    val guiColumn: Int = config.getInt("gui.position.column")
    val guiPage: Int = config.getInt("gui.position.page").coerceAtLeast(1)

    val guiLore: List<String> = config.getStrings("gui.lore")

    /** The placeholder or expression a read track takes its number from, or null for a counted track. */
    val valueExpression: String? = config.getStringOrNull("value")?.takeIf { it.isNotBlank() }

    /** Where to read how far the value is toward its next whole number, from 0 to 100, or null when nothing tells. */
    val progressExpression: String? = config.getStringOrNull("value-progress")?.takeIf { it.isNotBlank() }
        ?: valueExpression?.let(NextStep::progressPlaceholder)

    /** Plugins the value comes from that are not on the server. Its number stays what it was until they are. */
    val missingPlugins: Set<String> = valueExpression?.let(PlaceholderPlugins::of).orEmpty()
        .filterTo(mutableSetOf()) { Bukkit.getPluginManager().getPlugin(it) == null }

    // those plugins bring their own triggers, which libreforge would report as mistakes in the file
    private val updateTriggers: List<String> = config.getStrings("update-triggers")
        .filter { missingPlugins.isEmpty() || Triggers[it] != null }

    val countType: CountType = when (config.getStringOrNull("count-type")?.lowercase()) {
        null, "", "total" -> CountType.TOTAL
        "highest" -> CountType.HIGHEST
        else -> throw IllegalArgumentException("count-type must be total or highest")
    }

    private val countMethods: List<Counter> = config.getSubsections("count-methods").mapNotNull {
        Counters.compile(it, ViolationContext(plugin, "Track $id count-methods"))
    }

    private val updateCounters: List<Counter> = updateTriggers.mapNotNull { trigger ->
        Counters.compile(
            TransientConfig(mapOf<String, Any>("trigger" to trigger)),
            ViolationContext(plugin, "Track $id update-triggers")
        )
    }

    val isCounted: Boolean = valueExpression == null

    val conditions: ConditionList = Conditions.compile(
        config.getSubsections("conditions"),
        ViolationContext(plugin, "Track $id conditions")
    )

    val hasConditions: Boolean = config.getSubsections("conditions").isNotEmpty()

    val ladder: TierLadder

    val maxTier: Int
        get() = ladder.maxTier()

    val tierRewards: Map<Int, Chain?>
    val allTierRewards: Chain?

    val completionEffects: Chain? = Effects.compileChain(
        config.getSubsections("completion-effects"),
        NormalExecutorFactory.create(),
        ViolationContext(plugin, "Track $id completion-effects")
    )

    /** True when a count method, trigger, effect or condition did not compile (libreforge logged which). */
    val incomplete: Boolean

    init {
        if (valueExpression == null && !config.has("count-methods")) {
            throw IllegalArgumentException("a track needs a value or count-methods (count-methods: [] for a track " +
                    "fed only by give_track_progress or /royallevels givetrack)")
        }
        if (valueExpression != null && config.getSubsections("count-methods").isNotEmpty()) {
            throw IllegalArgumentException("a track takes a value or count-methods, not both")
        }

        val formula = config.getStringOrNull("tier-formula")
        val configured: List<Double> = if (formula != null) {
            val max = config.getIntOrNull("max-tier")
                ?: throw IllegalArgumentException("tier-formula needs max-tier")
            (1..max).map { tier ->
                evaluateExpression(formula, placeholderContext(injectable = NumberInjectable("tier" to tier, "level" to tier)))
            }
        } else {
            config.getDoubles("tier-requirements")
        }
        if (configured.isEmpty()) {
            throw IllegalArgumentException("a track needs tier-requirements, or tier-formula with max-tier")
        }
        val requirements = TierLadder.reachable(configured) { plugin.logger.warning("Track $id: $it") }

        val rawXp = config.get("tier-xp")
        val tierXp: List<Double> = when (rawXp) {
            null -> throw IllegalArgumentException("a track needs tier-xp")
            is List<*> -> config.getDoubles("tier-xp")
            else -> {
                val expression = rawXp.toString()
                (1..requirements.size).map { tier ->
                    evaluateExpression(expression, placeholderContext(injectable = NumberInjectable("tier" to tier, "level" to tier)))
                }
            }
        }
        if (rawXp is List<*> && tierXp.size < requirements.size) {
            plugin.logger.warning("Track $id: tier-xp lists ${tierXp.size} tiers but the track has " +
                    "${requirements.size}; the tiers without an entry pay no level XP")
        }
        ladder = TierLadder(requirements, tierXp)

        val rewards = mutableMapOf<Int, Chain?>()
        var all: Chain? = null
        for (subsection in config.getSubsections("tier-up-effects")) {
            val tierValue = subsection.getString("tier")
            val chain = Effects.compileChain(
                subsection.getSubsections("effects"),
                NormalExecutorFactory.create(),
                ViolationContext(plugin, "Track $id tier-up-effects (tier $tierValue)")
            )
            if (tierValue.equals("all", ignoreCase = true)) {
                all = chain
            } else {
                tierValue.toIntOrNull()?.let { rewards[it] = chain }
            }
        }
        tierRewards = rewards
        allTierRewards = all

        incomplete = countMethods.size < config.getSubsections("count-methods").size
                || updateCounters.size < updateTriggers.size
                || conditions.size < config.getSubsections("conditions").size
    }

    // placeholders are registered only once the file is accepted, so a rejected edit never repoints them
    override fun onRegister() {
        registerPlaceholders()
        val counting = object : Accumulator {
            override fun accept(player: Player, count: Double) = LevelService.countTrack(player, this@Track, count)
        }
        for (counter in countMethods) {
            counter.bind(counting)
        }
        val reading = object : Accumulator {
            override fun accept(player: Player, count: Double) = LevelService.readSoon(player, this@Track)
        }
        for (counter in updateCounters) {
            counter.bind(reading)
        }
    }

    override fun onRemove() {
        for (counter in countMethods) {
            counter.unbind()
        }
        for (counter in updateCounters) {
            counter.unbind()
        }
    }

    /**
     * libreforge counters only count triggers dispatched on a player. Some triggers, such as EcoMinions'
     * minion_upgrade, are dispatched on something else (the minion) and name the player in the trigger
     * data instead; [OwnerCounting] hands those here, with the dispatch moved onto that player.
     */
    fun acceptOwnerDispatch(dispatch: DispatchedTrigger, player: Player) {
        for (counter in countMethods) {
            if (counter.trigger != dispatch.trigger) continue
            count(counter, dispatch, player)?.let { LevelService.countTrack(player, this, it) }
        }
        for (counter in updateCounters) {
            if (counter.trigger != dispatch.trigger) continue
            if (count(counter, dispatch, player) != null) LevelService.readSoon(player, this)
        }
    }

    private fun count(counter: Counter, dispatch: DispatchedTrigger, player: Player): Double? {
        if (!counter.filters.isMet(dispatch.data)) return null
        if (!counter.conditions.areMetAndTrigger(dispatch)) return null
        val (argumentsMet, met, notMet) = counter.arguments.checkMet(counter, dispatch)
        if (!argumentsMet) {
            notMet.forEach { it.ifNotMet(counter, dispatch) }
            return null
        }
        met.forEach { it.ifMet(counter, dispatch) }
        val context = placeholderContext(player = player, injectable = counter.config)
        counter.valueExpression?.let { return evaluateExpression(it, context) }
        counter.multiplierExpression?.let { return dispatch.data.value * evaluateExpression(it, context) }
        return dispatch.data.value
    }

    fun tierOf(value: Double): Int = ladder.tierFor(value)

    /** Fills the track placeholders into GUI and message lines; %description% and %gui_lore% expand to several lines. */
    fun addPlaceholdersInto(lines: List<String>, player: Player): List<String> {
        val value = LevelService.trackValue(player, this)
        val tier = tierOf(value)
        fun String.fill(): String {
            val next = ladder.requirement(tier + 1)
            val previous = ladder.requirement(tier)
            val percent = if (tier >= maxTier) 100.0
            else ((value - previous) / (next - previous) * 100).coerceIn(0.0, 100.0)
            return this
                .replace("%track%", name)
                .replace("%tier%", tier.toString())
                .replace("%tier_numeral%", tier.toNumeral())
                .replace("%max_tier%", maxTier.toString())
                .replace("%max_tier_numeral%", maxTier.toNumeral())
                .replace("%value%", value.pretty())
                .replace("%next_required%", if (tier >= maxTier) plugin.langYml.getString("infinity") else next.pretty())
                .replace("%percent%", percent.toInt().toString())
                .replace("%xp_earned%", ladder.xpAt(tier).pretty())
                .replace("%xp_total%", ladder.totalXp().pretty())
                .replace("%tier_xp%", ladder.xpOf(tier + 1).pretty())
        }
        return lines.flatMap { line ->
            val margin = " ".repeat(line.length - line.trimStart().length)
            when {
                line.contains("%gui_lore%") -> guiLore.flatMap { inner ->
                    if (inner.contains("%description%")) descriptionLines.map { margin + it } else listOf(margin + inner)
                }
                line.contains("%description%") -> descriptionLines.map { margin + it }
                else -> listOf(line)
            }
        }.map { it.fill() }
    }

    private fun registerPlaceholders() {
        if (id in Tracks.RESERVED || Tracks.RESERVED_PATTERN.matches(id)) {
            plugin.logger.warning("Track $id: '$id' is also the name of a RoyalLevels placeholder, so " +
                    "%royallevels_$id% means that placeholder, not this track. Rename the file to use it.")
            return
        }
        PlayerPlaceholder(plugin, id) { player -> tierOf(LevelService.trackValue(player, this)).toString() }.register()
        PlayerPlaceholder(plugin, "${id}_numeral") { player ->
            tierOf(LevelService.trackValue(player, this)).toNumeral()
        }.register()
        PlayerPlaceholder(plugin, "${id}_value") { player -> LevelService.trackValue(player, this).pretty() }.register()
        PlayerPlaceholder(plugin, "${id}_xp") { player ->
            ladder.xpAt(tierOf(LevelService.trackValue(player, this))).pretty()
        }.register()
        PlayerlessPlaceholder(plugin, "${id}_max_tier") { maxTier.toString() }.register()
        PlayerlessPlaceholder(plugin, "${id}_name") { name }.register()
    }
}
