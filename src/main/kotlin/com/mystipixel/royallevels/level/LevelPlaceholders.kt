package com.mystipixel.royallevels.level

import com.mystipixel.royallevels.hooks.Boards
import com.mystipixel.royallevels.plugin
import com.mystipixel.royallevels.pretty
import com.willfp.eco.core.placeholder.PlayerPlaceholder
import com.willfp.eco.core.placeholder.PlayerlessPlaceholder
import com.willfp.eco.util.toNumeral

/**
 * The %royallevels_...% placeholders about the overall level. Track, reward and leaderboard
 * placeholders are registered by Track, Reward and Boards.
 */
object LevelPlaceholders {

    fun register() {
        PlayerPlaceholder(plugin, "level") { LevelService.level(it).toString() }.register()
        PlayerPlaceholder(plugin, "level_numeral") { LevelService.level(it).toNumeral() }.register()
        PlayerPlaceholder(plugin, "current_xp") { LevelService.displayProgress(it).first.pretty() }.register()
        PlayerPlaceholder(plugin, "required_xp") { LevelService.displayProgress(it).second.pretty() }.register()
        PlayerPlaceholder(plugin, "total_xp") { LevelService.totalXp(it).pretty() }.register()
        PlayerPlaceholder(plugin, "bonus_xp") { LevelService.bonusXp(it).pretty() }.register()
        PlayerPlaceholder(plugin, "percent") {
            val (current, required) = LevelService.displayProgress(it)
            if (required.isInfinite() || required <= 0) "100" else (current / required * 100).coerceIn(0.0, 100.0).pretty()
        }.register()
        PlayerPlaceholder(plugin, "prefix") { LevelSettings.prefix(LevelService.level(it)) }.register()
        PlayerPlaceholder(plugin, "rank") { player ->
            Boards.rank(player.uniqueId)?.toString() ?: plugin.langYml.getString("top.empty-position")
        }.register()
        NextSteps.registerPlaceholders()
        PlayerlessPlaceholder(plugin, "max_level") { LevelSettings.displayMaxLevel().toString() }.register()
    }
}
