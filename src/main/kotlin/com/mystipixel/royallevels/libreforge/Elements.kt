package com.mystipixel.royallevels.libreforge

import com.mystipixel.royallevels.api.event.PlayerLevelUpEvent
import com.mystipixel.royallevels.api.event.PlayerTrackTierUpEvent
import com.mystipixel.royallevels.level.LevelService
import com.mystipixel.royallevels.tracks.Tracks
import com.willfp.eco.core.config.interfaces.Config
import com.willfp.libreforge.ArgType
import com.willfp.libreforge.Dispatcher
import com.willfp.libreforge.NoCompileData
import com.willfp.libreforge.ProvidedHolder
import com.willfp.libreforge.arguments
import com.willfp.libreforge.conditions.Condition
import com.willfp.libreforge.conditions.Conditions
import com.willfp.libreforge.effects.Effect
import com.willfp.libreforge.effects.Effects
import com.willfp.libreforge.effects.templates.MultiplierEffect
import com.willfp.libreforge.get
import com.willfp.libreforge.getDoubleFromExpression
import com.willfp.libreforge.toDispatcher
import com.willfp.libreforge.triggers.Trigger
import com.willfp.libreforge.triggers.TriggerData
import com.willfp.libreforge.triggers.TriggerParameter
import com.willfp.libreforge.triggers.Triggers
import com.willfp.libreforge.updateEffects
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority

/**
 * RoyalLevels' libreforge triggers, conditions and effects. They work in every libreforge plugin.
 * libreforge registers each one as a listener itself, so none of them go in loadListeners().
 */
object Elements {

    fun register() {
        Triggers.register(TriggerGainLevelXp)
        Triggers.register(TriggerLevelUpOverall)
        Triggers.register(TriggerTierUpTrack)
        Conditions.register(ConditionHasOverallLevel)
        Conditions.register(ConditionBelowOverallLevel)
        Conditions.register(ConditionHasTrackTier)
        Effects.register(EffectGiveLevelXp)
        Effects.register(EffectGiveTrackProgress)
        Effects.register(EffectLevelXpMultiplier)
    }

    // ---- triggers (dispatched by LevelService) ----

    object TriggerGainLevelXp : Trigger("gain_level_xp") {
        override val description = "Fires when the player gains overall level XP."
        override val categories = setOf("player")
        override val parameterDescriptions = mapOf(
            TriggerParameter.VALUE to "The amount of level XP gained."
        )
        override val parameters = setOf(
            TriggerParameter.PLAYER,
            TriggerParameter.LOCATION,
            TriggerParameter.VALUE
        )
    }

    object TriggerLevelUpOverall : Trigger("level_up_overall") {
        override val description = "Fires when the player's overall level goes up, once for each level."
        override val categories = setOf("player")
        override val parameterDescriptions = mapOf(
            TriggerParameter.VALUE to "The new overall level."
        )
        override val parameters = setOf(
            TriggerParameter.PLAYER,
            TriggerParameter.LOCATION,
            TriggerParameter.VALUE
        )
    }

    object TriggerTierUpTrack : Trigger("tier_up_track") {
        override val description = "Fires when the player reaches a new tier on a RoyalLevels track."
        override val categories = setOf("player")
        override val parameterDescriptions = mapOf(
            TriggerParameter.TEXT to "The track id.",
            TriggerParameter.VALUE to "The new tier."
        )
        override val parameters = setOf(
            TriggerParameter.PLAYER,
            TriggerParameter.LOCATION,
            TriggerParameter.TEXT,
            TriggerParameter.VALUE
        )
    }

    // ---- conditions ----

    object ConditionHasOverallLevel : Condition<NoCompileData>("has_overall_level") {
        override val description = "Passes when the player's overall level is at or above the minimum."
        override val categories = setOf("player")
        override val arguments = arguments {
            require(
                "level",
                "You must specify the level!",
                description = "The minimum overall level.",
                type = ArgType.EXPRESSION
            )
        }

        override fun isMet(dispatcher: Dispatcher<*>, config: Config, holder: ProvidedHolder,
                           compileData: NoCompileData): Boolean {
            val player = dispatcher.get<Player>() ?: return false
            return LevelService.level(player) >= config.getIntFromExpression("level", player)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun handle(event: PlayerLevelUpEvent) {
            event.player.toDispatcher().updateEffects()
        }
    }

    object ConditionBelowOverallLevel : Condition<NoCompileData>("below_overall_level") {
        override val description = "Passes when the player's overall level is below the given level."
        override val categories = setOf("player")
        override val arguments = arguments {
            require(
                "level",
                "You must specify the level!",
                description = "The level the player must be below.",
                type = ArgType.EXPRESSION
            )
        }

        override fun isMet(dispatcher: Dispatcher<*>, config: Config, holder: ProvidedHolder,
                           compileData: NoCompileData): Boolean {
            val player = dispatcher.get<Player>() ?: return false
            return LevelService.level(player) < config.getIntFromExpression("level", player)
        }
    }

    object ConditionHasTrackTier : Condition<NoCompileData>("has_track_tier") {
        override val description = "Passes when the player has reached at least the given tier on a RoyalLevels track."
        override val categories = setOf("player")
        override val arguments = arguments {
            require(
                "track",
                "You must specify the track!",
                description = "The track id.",
                type = ArgType.STRING
            )
            require(
                "tier",
                "You must specify the tier!",
                description = "The minimum tier.",
                type = ArgType.EXPRESSION
            )
        }

        override fun isMet(dispatcher: Dispatcher<*>, config: Config, holder: ProvidedHolder,
                           compileData: NoCompileData): Boolean {
            val player = dispatcher.get<Player>() ?: return false
            val track = Tracks.getByID(config.getString("track").lowercase()) ?: return false
            return track.tierOf(LevelService.trackValue(player, track)) >= config.getIntFromExpression("tier", player)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun handle(event: PlayerTrackTierUpEvent) {
            event.player.toDispatcher().updateEffects()
        }
    }

    // ---- effects ----

    object EffectGiveLevelXp : Effect<NoCompileData>("give_level_xp") {
        override val description = "Gives the player overall level XP. level_xp_multiplier applies to it."
        override val categories = setOf("player")
        override val parameters = setOf(TriggerParameter.PLAYER)
        override val arguments = arguments {
            require(
                "amount",
                "You must specify the amount of XP to give!",
                description = "The amount of level XP to give.",
                type = ArgType.EXPRESSION
            )
        }

        override fun onTrigger(config: Config, data: TriggerData, compileData: NoCompileData): Boolean {
            val player = data.player ?: return false
            return LevelService.giveLevelXp(player, config.getDoubleFromExpression("amount", data))
        }
    }

    object EffectGiveTrackProgress : Effect<NoCompileData>("give_track_progress") {
        override val description = "Adds to a counted RoyalLevels track, as if one of its count methods had fired."
        override val categories = setOf("player")
        override val parameters = setOf(TriggerParameter.PLAYER)
        override val arguments = arguments {
            require(
                "track",
                "You must specify the track!",
                description = "The id of a track that uses count-methods.",
                type = ArgType.STRING
            )
            require(
                "amount",
                "You must specify the amount!",
                description = "How much to add (for count-type highest, the value to compare).",
                type = ArgType.EXPRESSION
            )
        }

        override fun onTrigger(config: Config, data: TriggerData, compileData: NoCompileData): Boolean {
            val player = data.player ?: return false
            val track = Tracks.getByID(config.getString("track").lowercase()) ?: return false
            if (!track.isCounted) {
                return false
            }
            return LevelService.giveTrackProgress(player, track, config.getDoubleFromExpression("amount", data))
        }
    }

    object EffectLevelXpMultiplier : MultiplierEffect("level_xp_multiplier") {
        override val description = "Multiplies level XP from give_level_xp while the holder is active. Never applies to track tier XP."
        override val categories = setOf("player")

        fun multiplierFor(player: Player): Double = getMultiplier(player.toDispatcher())
    }
}
