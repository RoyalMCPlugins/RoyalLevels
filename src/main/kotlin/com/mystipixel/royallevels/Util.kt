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

/**
 * The files in a config folder that are not valid YAML. libreforge reads every file in a folder before it
 * loads any of them, so one broken file would otherwise empty the whole category on reload.
 */
internal fun brokenConfigFiles(owner: com.willfp.eco.core.EcoPlugin, directory: String): List<String> =
    owner.dataFolder.resolve(directory).walk()
        .filter { it.isFile && it.name.endsWith(".yml") && !it.nameWithoutExtension.startsWith("_") }
        .mapNotNull { file ->
            try {
                com.willfp.eco.core.config.Configs.fromFile(file)
                null
            } catch (e: Exception) {
                "${file.relativeTo(owner.dataFolder).path} (${e.message?.lineSequence()?.firstOrNull() ?: e.javaClass.simpleName})"
            }
        }
        .toList()

/** Logs the broken files and returns true when the category should keep what it has. */
internal fun keepLastGoodOnBrokenYaml(owner: com.willfp.eco.core.EcoPlugin, directory: String): Boolean {
    val broken = brokenConfigFiles(owner, directory)
    if (broken.isEmpty()) return false
    for (file in broken) {
        owner.logger.severe("$file is not valid YAML.")
    }
    owner.logger.severe("Nothing in $directory/ was reloaded: the last good version of every file stays until " +
            "the broken file is fixed.")
    return true
}
