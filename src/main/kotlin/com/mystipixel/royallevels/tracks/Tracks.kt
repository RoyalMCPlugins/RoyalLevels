package com.mystipixel.royallevels.tracks

import com.mystipixel.royallevels.keepLastGoodOnBrokenYaml
import com.willfp.eco.core.config.interfaces.Config
import com.willfp.libreforge.loader.LibreforgePlugin
import com.willfp.libreforge.loader.configs.RegistrableCategory

/**
 * tracks/<id>.yml. A file that fails to load, or loses a count method, trigger or condition that
 * libreforge could not read, keeps its last good version until it is fixed.
 */
object Tracks : RegistrableCategory<Track>("track", "tracks") {
    override val supportsSharing = false

    /** Placeholder ids the plugin uses itself; a track with one of these ids gets no placeholders. */
    val RESERVED = setOf(
        "level", "level_numeral", "current_xp", "required_xp", "total_xp", "bonus_xp", "percent",
        "percentage_progress", "prefix", "rank", "max_level", "top", "ironman", "season"
    )

    private var previous: Map<String, Track> = emptyMap()

    private var frozen = false

    override fun clear(plugin: LibreforgePlugin) {
        frozen = keepLastGoodOnBrokenYaml(plugin, directory)
        if (frozen) return
        previous = registry.values().associateBy { it.id }
        registry.clear()
    }

    override fun acceptConfig(plugin: LibreforgePlugin, id: String, config: Config) {
        if (frozen) return
        val old = previous[id]
        val track = try {
            Track(id, config)
        } catch (e: Exception) {
            plugin.logger.severe("tracks/$id.yml did not load (${e.message}); " +
                    if (old != null) "keeping the last good version." else "it is skipped.")
            old?.let { registry.register(it) }
            return
        }
        if (track.incomplete && old != null) {
            plugin.logger.severe("tracks/$id.yml has a trigger, count method or condition that did not load " +
                    "(see above); keeping the last good version.")
            registry.register(old)
            return
        }
        registry.register(track)
    }
}
