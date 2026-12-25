package com.mystipixel.royallevels.tracks

import com.mystipixel.royallevels.SelfLoading
import com.mystipixel.royallevels.loadAroundBrokenYaml
import com.mystipixel.royallevels.loadLaterCategories
import com.willfp.eco.core.config.interfaces.Config
import com.willfp.libreforge.loader.LibreforgePlugin
import com.willfp.libreforge.loader.configs.RegistrableCategory

/**
 * tracks/<id>.yml. A file that fails to load, or loses a count method, trigger or condition that
 * libreforge could not read, keeps its last good version until it is fixed.
 */
object Tracks : RegistrableCategory<Track>("track", "tracks"), SelfLoading {
    override val supportsSharing = false

    /** Placeholder ids the plugin uses itself; a track with one of these ids gets no placeholders. */
    val RESERVED = setOf(
        "level", "level_numeral", "current_xp", "required_xp", "total_xp", "bonus_xp", "percent",
        "percentage_progress", "prefix", "rank", "max_level", "top", "ironman", "season", "season_name"
    )

    /** %royallevels_next_1% and so on. */
    val RESERVED_PATTERN = Regex("next_\\d+(_name|_tier|_percent|_xp)?")

    private var previous: Map<String, Track> = emptyMap()

    private var frozen = false

    override fun clear(plugin: LibreforgePlugin) {
        if (selfLoad(plugin, force = false)) {
            loadLaterCategories(plugin, this)
        }
    }

    // a file that is not valid YAML stops libreforge reading the folder, so the rest load here
    override fun selfLoad(owner: LibreforgePlugin, force: Boolean): Boolean {
        frozen = false
        previous = registry.values().associateBy { it.id }
        registry.clear()
        frozen = loadAroundBrokenYaml(owner, directory,
            accept = { id, config -> load(owner, id, config) },
            keep = { id -> previous[id]?.let { registry.register(it) } },
            force = force)
        return frozen
    }

    override fun acceptConfig(plugin: LibreforgePlugin, id: String, config: Config) {
        if (frozen) return
        load(plugin, id, config)
    }

    private fun load(plugin: LibreforgePlugin, id: String, config: Config) {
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
