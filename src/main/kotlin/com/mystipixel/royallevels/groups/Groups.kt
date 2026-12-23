package com.mystipixel.royallevels.groups

import com.mystipixel.royallevels.SelfLoading
import com.mystipixel.royallevels.loadAroundBrokenYaml
import com.mystipixel.royallevels.loadLaterCategories
import com.willfp.eco.core.config.interfaces.Config
import com.willfp.libreforge.loader.LibreforgePlugin
import com.willfp.libreforge.loader.configs.RegistrableCategory

object Groups : RegistrableCategory<Group>("group", "groups"), SelfLoading {
    override val supportsSharing = false

    private var frozen = false

    override fun clear(plugin: LibreforgePlugin) {
        if (selfLoad(plugin, force = false)) {
            loadLaterCategories(plugin, this)
        }
    }

    // a file that is not valid YAML stops libreforge reading the folder, so the rest load here
    override fun selfLoad(owner: LibreforgePlugin, force: Boolean): Boolean {
        frozen = false
        val previous = registry.values().associateBy { it.id }
        registry.clear()
        frozen = loadAroundBrokenYaml(owner, directory,
            accept = { id, config -> registry.register(Group(id, config)) },
            keep = { id -> previous[id]?.let { registry.register(it) } },
            force = force)
        return frozen
    }

    override fun acceptConfig(plugin: LibreforgePlugin, id: String, config: Config) {
        if (frozen) return
        registry.register(Group(id, config))
    }
}
