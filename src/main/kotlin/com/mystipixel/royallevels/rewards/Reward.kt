package com.mystipixel.royallevels.rewards

import com.mystipixel.royallevels.NumberInjectable
import com.mystipixel.royallevels.level.LevelService
import com.mystipixel.royallevels.plugin
import com.willfp.eco.core.config.interfaces.Config
import com.willfp.eco.core.placeholder.PlayerPlaceholder
import com.willfp.eco.core.placeholder.PlayerStaticPlaceholder
import com.willfp.eco.core.placeholder.PlayerlessPlaceholder
import com.willfp.eco.core.placeholder.context.placeholderContext
import com.willfp.eco.core.registry.KRegistrable
import com.willfp.eco.util.evaluateExpression
import com.willfp.eco.util.formatEco
import com.willfp.eco.util.toNiceString
import com.willfp.eco.util.toNumeral
import com.willfp.libreforge.Holder
import com.willfp.libreforge.ViolationContext
import com.willfp.libreforge.conditions.ConditionList
import com.willfp.libreforge.conditions.Conditions
import com.willfp.libreforge.effects.EffectList
import com.willfp.libreforge.effects.Effects
import org.bukkit.entity.Player
import java.util.concurrent.ConcurrentHashMap

/**
 * A reward from rewards/<id>.yml: permanent libreforge effects that scale with %level%, the same file
 * as an EcoSkills effect. Its level comes from the rewards: list in config.yml and the player's level.
 */
class Reward(
    override val id: String,
    val config: Config
) : KRegistrable {
    val name: String = config.getFormattedString("name")

    private val unformattedDescription = config.getString("description")

    private val placeholderExpressions: List<Pair<String, String>> = buildList {
        add("placeholder" to config.getString("placeholder"))
        for (key in config.getSubsection("placeholders").getKeys(false)) {
            add(key to config.getString("placeholders.$key"))
        }
    }

    private val effects: EffectList
    private val conditions: ConditionList

    /** True when an effect or condition in the file did not compile (libreforge logged which). */
    val incomplete: Boolean

    private val holders = ConcurrentHashMap<Int, Holder>()

    init {
        // %level% in the effects is this reward's level for the player, read when the holder enables
        config.injectPlaceholders(
            PlayerStaticPlaceholder("level") { player -> LevelService.rewardLevel(player, id).toString() }
        )

        val effectConfigs = config.getSubsections("effects")
        val conditionConfigs = config.getSubsections("conditions")
        effects = Effects.compile(effectConfigs, ViolationContext(plugin, "Reward $id effects"))
        conditions = Conditions.compile(conditionConfigs, ViolationContext(plugin, "Reward $id conditions"))
        incomplete = effects.size < effectConfigs.size || conditions.size < conditionConfigs.size

    }

    // registered only once the file is accepted, so a rejected edit never repoints them
    override fun onRegister() {
        PlayerPlaceholder(plugin, id) { player -> LevelService.rewardLevel(player, id).toString() }.register()
        PlayerPlaceholder(plugin, "${id}_numeral") { player -> LevelService.rewardLevel(player, id).toNumeral() }
            .register()
        PlayerlessPlaceholder(plugin, "${id}_name") { name }.register()
        PlayerPlaceholder(plugin, "${id}_description") { player ->
            getDescription(LevelService.rewardLevel(player, id))
        }.register()
    }

    /** The holder for one reward level; a new level is a new holder, so permanent effects re-apply. */
    fun holder(level: Int): Holder? = if (level <= 0) null else holders.computeIfAbsent(level) {
        RewardHolder(plugin.createNamespacedKey("reward_${id}_$it"), effects, conditions)
    }

    fun getDescription(level: Int): String {
        var desc = unformattedDescription
        val context = placeholderContext(injectable = NumberInjectable("level" to level))
        for ((key, expression) in placeholderExpressions) {
            if (expression.isBlank()) {
                continue
            }
            desc = desc.replace("%$key%", evaluateExpression(expression, context).toNiceString())
        }
        return desc.formatEco(context)
    }

    /** Fills %royallevels_<id>%, _numeral and _description for a given reward level. */
    fun addPlaceholdersInto(text: String, level: Int, player: Player?): String = text
        .replace("%royallevels_${id}_numeral%", level.toNumeral())
        .replace("%royallevels_${id}_description%", getDescription(level))
        .replace("%royallevels_${id}%", level.toString())

    private class RewardHolder(
        override val id: org.bukkit.NamespacedKey,
        override val effects: EffectList,
        override val conditions: ConditionList
    ) : Holder
}
