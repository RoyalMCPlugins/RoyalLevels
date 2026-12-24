package com.mystipixel.royallevels.hooks

import com.mystipixel.royallevels.level.LevelService
import com.mystipixel.royallevels.plugin
import com.willfp.eco.core.integrations.placeholder.PlaceholderManager
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.plugin.EventExecutor
import java.lang.reflect.Method
import java.util.UUID

/**
 * Which RoyalSkyblock profile a player is on. Reached by reflection only, so RoyalLevels runs with or
 * without RoyalSkyblock and with older versions of it.
 *
 * - Without RoyalSkyblock every player has one profile, "default".
 * - With it, the profile id comes from `RoyalSkyblockApi.activeProfileId` (newer versions) or the
 *   `%royalskyblock_profile_id%` placeholder. No id means the profile is still loading, and nothing is
 *   read or written until there is one.
 * - The coop member removed event (newer versions) takes a former member's line for that coop off the boards.
 * - The profile switched and deleted events (newer versions) make a switch take effect at once; older
 *   versions are covered by a check every two seconds.
 */
object ProfileHook {

    const val DEFAULT = "default"

    private var present = false
    private var apiProfile: Method? = null
    private var apiGamemode: Method? = null
    var hasEvents = false
        private set

    private object HookListener : Listener

    fun init() {
        present = Bukkit.getPluginManager().getPlugin("RoyalSkyblock") != null
        if (!present) {
            return
        }
        val api = runCatching { Class.forName("com.mystipixel.royalskyblock.api.RoyalSkyblockApi") }.getOrNull()
        apiProfile = api?.let { runCatching { it.getMethod("activeProfileId", UUID::class.java) }.getOrNull() }
        apiGamemode = api?.let { runCatching { it.getMethod("profileGamemode", UUID::class.java) }.getOrNull() }

        val switched = listen("com.mystipixel.royalskyblock.api.ProfileSwitchEvent") { event ->
            val player = event.javaClass.getMethod("getPlayer").invoke(event) as? Player
            if (player != null) {
                LevelService.profileChanged(player)
            }
        }
        val deleted = listen("com.mystipixel.royalskyblock.api.ProfileDeleteEvent") { event ->
            val id = event.javaClass.getMethod("getProfileId").invoke(event) as? UUID
            if (id != null) {
                LevelService.profileDeleted(id.toString())
            }
        }
        // a member who left, was kicked or voted out keeps no line for that coop on the boards
        listen("com.mystipixel.royalskyblock.api.CoopMemberRemoveEvent") { event ->
            val id = event.javaClass.getMethod("getProfileId").invoke(event) as? UUID
            val member = event.javaClass.getMethod("getMember").invoke(event) as? UUID
            if (id != null && member != null) {
                LevelService.coopMemberRemoved(member, id.toString())
            }
        }
        hasEvents = switched && deleted
        plugin.logger.info("RoyalSkyblock found: levels are kept per profile" +
                if (hasEvents) "." else " (profile switches are picked up within two seconds; update " +
                        "RoyalSkyblock for instant switches and removal of deleted profiles from the leaderboard).")
    }

    private fun listen(className: String, handler: (Event) -> Unit): Boolean {
        val type = runCatching { Class.forName(className) }.getOrNull() ?: return false
        if (!Event::class.java.isAssignableFrom(type)) {
            return false
        }
        @Suppress("UNCHECKED_CAST")
        Bukkit.getPluginManager().registerEvent(
            type as Class<out Event>, HookListener, EventPriority.MONITOR,
            EventExecutor { _, event ->
                if (type.isInstance(event)) {
                    try {
                        handler(event)
                    } catch (e: Exception) {
                        plugin.logger.warning("Could not handle ${type.simpleName}: ${e.message}")
                    }
                }
            }, plugin
        )
        return true
    }

    val isPresent: Boolean
        get() = present

    /** The player's current profile key, or null while their profile is still loading. */
    fun profileKey(player: Player): String? {
        if (!present) {
            return DEFAULT
        }
        apiProfile?.let { method ->
            return runCatching { (method.invoke(null, player.uniqueId) as? UUID)?.toString() }.getOrNull()
        }
        val raw = PlaceholderManager.translatePlaceholders("%royalskyblock_profile_id%", player).trim()
        return raw.takeIf { it.isNotEmpty() && !it.contains('%') }
    }

    /** Whether the player's current profile is an Ironman profile. */
    fun isIronman(player: Player): Boolean {
        if (!present) {
            return false
        }
        val mode = apiGamemode?.let { method ->
            runCatching { method.invoke(null, player.uniqueId) as? String }.getOrNull()
        } ?: PlaceholderManager.translatePlaceholders("%royalskyblock_gamemode%", player)
        return mode.trim().equals("ironman", ignoreCase = true)
    }
}
