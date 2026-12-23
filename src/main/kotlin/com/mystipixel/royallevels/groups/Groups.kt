package com.mystipixel.royallevels.groups

import com.mystipixel.royallevels.keepLastGoodOnBrokenYaml
import com.willfp.eco.core.config.interfaces.Config
import com.willfp.libreforge.loader.LibreforgePlugin
import com.willfp.libreforge.loader.configs.RegistrableCategory

object Groups : RegistrableCategory<Group>("group", "groups") {
    override val supportsSharing = false

    private var frozen = false

    override fun clear(plugin: LibreforgePlugin) {
        frozen = keepLastGoodOnBrokenYaml(plugin, directory)
        if (frozen) return
        registry.clear()
    }

    override fun acceptConfig(plugin: LibreforgePlugin, id: String, config: Config) {
        if (frozen) return
        registry.register(Group(id, config))
    }
}
