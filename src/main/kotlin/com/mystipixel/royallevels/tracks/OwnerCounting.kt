package com.mystipixel.royallevels.tracks

import com.willfp.libreforge.get
import com.willfp.libreforge.toDispatcher
import com.willfp.libreforge.triggers.event.TriggerDispatchEvent
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener

/**
 * Counts triggers that libreforge dispatches on something other than a player but that name a player in
 * their data, such as EcoMinions' minion_upgrade (dispatched on the minion, with the owner as the player).
 * libreforge's own counters skip those, so a track counting minion upgrades would never move without this.
 * Triggers dispatched on a player are left to libreforge, so nothing is counted twice.
 */
object OwnerCounting : Listener {
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onDispatch(event: TriggerDispatchEvent) {
        if (event.dispatcher.get<Player>() != null) return
        val player = event.trigger.data.player ?: return
        val dispatch = event.trigger.copy(dispatcher = player.toDispatcher())
        for (track in Tracks.values()) {
            track.acceptOwnerDispatch(dispatch, player)
        }
    }
}
