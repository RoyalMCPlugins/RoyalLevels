package com.mystipixel.royallevels.rewards

import com.mystipixel.royallevels.SelfLoading
import com.mystipixel.royallevels.loadAroundBrokenYaml
import com.mystipixel.royallevels.loadLaterCategories
import com.willfp.eco.core.config.interfaces.Config
import com.willfp.libreforge.loader.LibreforgePlugin
import com.willfp.libreforge.loader.configs.RegistrableCategory

/**
 * rewards/<id>.yml. A file that fails to load, or loses an effect or condition libreforge could not
 * read, keeps its last good version until it is fixed.
 */
object Rewards : RegistrableCategory<Reward>("reward", "rewards"), SelfLoading {
    override val supportsSharing = false

    private var previous: Map<String, Reward> = emptyMap()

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
        val reward = try {
            Reward(id, config)
        } catch (e: Exception) {
            plugin.logger.severe("rewards/$id.yml did not load (${e.message}); " +
                    if (old != null) "keeping the last good version." else "it is skipped.")
            old?.let { registry.register(it) }
            return
        }
        if (reward.incomplete && old != null) {
            plugin.logger.severe("rewards/$id.yml has an effect or condition that did not load (see above); " +
                    "keeping the last good version.")
            registry.register(old)
            return
        }
        registry.register(reward)
    }
}
