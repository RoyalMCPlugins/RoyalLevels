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
