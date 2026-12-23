package com.mystipixel.royallevels

import com.willfp.eco.core.placeholder.InjectablePlaceholder
import com.willfp.eco.core.placeholder.PlaceholderInjectable
import com.willfp.eco.core.placeholder.StaticPlaceholder
import java.text.DecimalFormat

/** Injects %level% (and, for tracks, %tier%) into an expression. */
class NumberInjectable(vararg pairs: Pair<String, Number>) : PlaceholderInjectable {
    private val placeholders = pairs.map { (id, value) -> StaticPlaceholder(id) { value.toString() } }

    override fun getPlaceholderInjections(): List<InjectablePlaceholder> = placeholders
    override fun addInjectablePlaceholder(p0: Iterable<InjectablePlaceholder>) = Unit
    override fun clearInjectedPlaceholders() = Unit
}

private val whole = DecimalFormat("#,##0")
private val decimal = DecimalFormat("#,##0.##")

/** XP and values as players see them: whole numbers without decimals, others to two places. */
fun Double.pretty(): String = when {
    this.isInfinite() -> plugin.langYml.getString("infinity")
    this == Math.floor(this) -> whole.format(this)
    else -> decimal.format(this)
}

/** A config folder read file by file, so one file that is not valid YAML does not stop the rest. */
internal class FolderRead(val good: List<Pair<String, com.willfp.eco.core.config.interfaces.Config>>, val broken: List<String>)

private val validId = Regex("^[a-z0-9_]+$")

/**
 * Reads a config folder the way libreforge does (same files, same order), but file by file. libreforge
 * reads every file before it loads any of them, so one broken file would otherwise empty the whole category.
 */
internal fun readFolder(owner: com.willfp.eco.core.EcoPlugin, directory: String): FolderRead {
    val good = mutableListOf<Pair<String, com.willfp.eco.core.config.interfaces.Config>>()
    val broken = mutableListOf<String>()
    owner.dataFolder.resolve(directory).walk()
        .filter { it.isFile && it.name.endsWith(".yml") && !it.nameWithoutExtension.startsWith("_") }
        .forEach { file ->
            try {
                good += file.nameWithoutExtension to com.willfp.eco.core.config.Configs.fromFile(file)
            } catch (e: Exception) {
                broken += file.nameWithoutExtension
                owner.logger.severe("${file.relativeTo(owner.dataFolder).path} is not valid YAML " +
                        "(${e.message?.lineSequence()?.firstOrNull() ?: e.javaClass.simpleName}); it is skipped " +
                        "until it is fixed, and its last good version, if any, stays.")
            }
        }
    return FolderRead(
        good.filter { validId.matches(it.first) }
            .sortedBy { it.first }
            .sortedBy { it.second.getInt("load-weight", 100) },
        broken
    )
}

/**
 * Loads a category itself when its folder holds a file that is not valid YAML, and returns true; libreforge
 * then fails to read the folder (and logs an error) but nothing is lost. Returns false when every file reads,
 * leaving the load to libreforge.
 */
internal fun loadAroundBrokenYaml(
    owner: com.willfp.eco.core.EcoPlugin,
    directory: String,
    accept: (String, com.willfp.eco.core.config.interfaces.Config) -> Unit,
    keep: (String) -> Unit,
    force: Boolean = false
): Boolean {
    val read = readFolder(owner, directory)
    if (read.broken.isEmpty() && !force) return false
    for ((id, config) in read.good) {
        try {
            accept(id, config)
        } catch (e: Exception) {
            owner.logger.severe("$directory/$id.yml did not load (${e.message}).")
        }
    }
    read.broken.forEach(keep)
    return true
}

/**
 * The config folders in load order. libreforge loads them all in one step, so when one folder holds a broken
 * file and libreforge stops, the folders after it would not load at all; that folder loads them itself.
 */
internal interface SelfLoading {
    /** Clears and loads the category; with [force], loads it here even when every file reads. */
    fun selfLoad(owner: com.willfp.libreforge.loader.LibreforgePlugin, force: Boolean): Boolean
}

internal fun loadLaterCategories(owner: com.willfp.libreforge.loader.LibreforgePlugin, after: SelfLoading) {
    val order = owner.loadConfigCategories().filterIsInstance<SelfLoading>()
    for (category in order.dropWhile { it !== after }.drop(1)) {
        category.selfLoad(owner, force = true)
    }
}
