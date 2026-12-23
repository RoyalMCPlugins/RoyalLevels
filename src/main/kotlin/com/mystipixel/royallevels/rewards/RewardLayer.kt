package com.mystipixel.royallevels.rewards

import com.mystipixel.royallevels.level.LevelService
import com.willfp.libreforge.ProvidedHolder
import com.willfp.libreforge.SimpleProvidedHolder
import com.willfp.libreforge.registerSpecificHolderProvider
import org.bukkit.entity.Player

/** Hands every player the holders of their current reward levels. */
object RewardLayer {
    private var registered = false

    fun register() {
        if (registered) {
            return
        }
        registered = true
        registerSpecificHolderProvider<Player> { player -> holdersFor(player) }
    }

    private fun holdersFor(player: Player): Collection<ProvidedHolder> {
        val levels = LevelService.rewardLevels(player)
        if (levels.isEmpty()) {
            return emptyList()
        }
        val out = ArrayList<ProvidedHolder>(levels.size)
        for ((id, level) in levels) {
            val holder = Rewards.getByID(id)?.holder(level) ?: continue
            out += SimpleProvidedHolder(holder)
        }
        return out
    }
}
