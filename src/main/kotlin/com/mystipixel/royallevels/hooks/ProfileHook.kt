package com.mystipixel.royallevels.hooks

import com.mystipixel.royalcommon.profile.ProfileAnswer
import com.mystipixel.royalcommon.profile.ProfileKey
import com.mystipixel.royalcommon.profile.ProfileListener
import com.mystipixel.royalcommon.profile.ProfileScope
import com.mystipixel.royalcommon.profile.Skyblock
import com.mystipixel.royallevels.level.LevelService
import com.mystipixel.royallevels.plugin
import com.mystipixel.royallevels.storage.Store
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * Which profile a player's level belongs to, as royal-common's [ProfileScope] answers it.
 *
 * - On a server without RoyalSkyblock every player has one level, under "default".
 * - With it, every profile has its own. No key means that the profile is still loading, or that nobody can tell: this
 *   server had RoyalSkyblock and it is gone, off or too old. Nothing is read or written until there is a key.
 *
 * The level itself is in eco's player data, which RoyalSkyblock keeps per profile and moves when it is added to a
 * server. So the helper moves no rows here: a line in the database follows the level it is about (see Store).
 */
object ProfileHook {

    const val DEFAULT = Store.NO_PROFILE

    @Volatile
    private var scope: ProfileScope? = null

    private object Changes : ProfileListener {
        override fun loaded(key: ProfileKey, join: Boolean) {
            Bukkit.getPlayer(key.player())?.let { LevelService.profileLoaded(it, key.scope()) }
        }

        override fun deleted(profile: UUID, owner: UUID, formerMembers: Set<UUID>) =
            LevelService.profileDeleted(profile.toString())

        // a member who left, was kicked or voted out keeps no line for that coop on the boards
        override fun memberRemoved(profile: UUID, member: UUID, forfeits: Boolean) =
            LevelService.coopMemberRemoved(member, profile.toString())

        override fun memberJoined(profile: UUID, member: UUID) =
            LevelService.coopMemberJoined(member, profile.toString())
    }

    /** [store] is null when the database is not open. */
    fun init(store: Store?) {
        val made = ProfileScope.builder(plugin)
            .perPlayerWord(DEFAULT)
            // when that can't be known, a plugins/RoyalSkyblock folder decides
            .hasProfileData { store == null || runCatching { store.anyProfileRows() }.getOrDefault(true) }
            .listener(Changes)
            .build()
        made.start()
        scope = made
        if (made.skyblock().state() == Skyblock.State.RUNNING) {
            plugin.logger.info("RoyalSkyblock found: levels are kept per profile.")
        }
    }

    fun stop() {
        scope?.stop()
    }

    /** Whether this server has no profiles. */
    val isPerPlayer: Boolean
        get() = scope?.isPerPlayer ?: false

    private fun now(player: Player): ProfileAnswer? = scope?.now(player.uniqueId)

    /** The player's current profile key, or null while there is none to use. */
    fun profileKey(player: Player): String? = now(player)?.key()?.scope()

    /** Whether there is no key and waiting does not help: staff have to act. */
    fun isClosed(player: Player): Boolean = now(player)?.let { !it.ready() && !it.reason().passing() } ?: true

    /** Whether the player's current profile is an Ironman profile. */
    fun isIronman(player: Player): Boolean = scope?.isIronman(player.uniqueId) ?: false

    /** Whether something that belongs to none of the player's profiles may be given to them here. */
    fun takesUnowned(player: Player): Boolean {
        val scope = scope ?: return false
        return scope.isPerPlayer || scope.skyblock().gamemode(player.uniqueId) != null && !isIronman(player)
    }

    /** The keys of every profile the player owns or is a member of. Another thread. */
    fun profilesOf(player: UUID): CompletableFuture<Set<String>> =
        scope?.skyblock()?.profilesOf(player)?.thenApply { list -> list.map { it.id().toString() }.toSet() }
            ?: CompletableFuture.completedFuture(emptySet())

    /** Staff say RoyalSkyblock was removed for good. False when it is on the server. */
    fun confirmRemoval(by: String): Boolean = scope?.confirmRemoval(by) ?: false
}
