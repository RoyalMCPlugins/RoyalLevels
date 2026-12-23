package com.mystipixel.royallevels.gui

import com.mystipixel.royallevels.groups.Group
import com.mystipixel.royallevels.groups.Groups
import com.mystipixel.royallevels.level.LevelService
import com.mystipixel.royallevels.level.LevelSettings
import com.mystipixel.royallevels.plugin
import com.mystipixel.royallevels.pretty
import com.mystipixel.royallevels.tracks.Track
import com.willfp.eco.core.cache.EcoCache
import com.willfp.eco.core.config.interfaces.Config
import com.willfp.eco.core.gui.addCustomSlots
import com.willfp.eco.core.gui.addPage
import com.willfp.eco.core.gui.addPageChanger
import com.willfp.eco.core.gui.component.ConfigButton
import com.willfp.eco.core.gui.component.LevelComponent
import com.willfp.eco.core.gui.component.LevelState
import com.willfp.eco.core.gui.component.PositionedComponent
import com.willfp.eco.core.gui.component.addComponent
import com.willfp.eco.core.gui.component.closeButton
import com.willfp.eco.core.gui.getSlotLocations
import com.willfp.eco.core.gui.menu
import com.willfp.eco.core.gui.menu.Menu
import com.willfp.eco.core.gui.menu.MenuLayer
import com.willfp.eco.core.gui.onLeftClick
import com.willfp.eco.core.gui.page.PageChanger
import com.willfp.eco.core.gui.setMask
import com.willfp.eco.core.gui.slot
import com.willfp.eco.core.gui.slot.Slot
import com.willfp.eco.core.items.Items
import com.willfp.eco.core.items.builder.ItemStackBuilder
import com.willfp.eco.core.items.builder.SkullBuilder
import com.willfp.eco.core.placeholder.context.placeholderContext
import com.willfp.eco.core.sound.PlayableSound
import com.willfp.eco.util.evaluateExpression
import com.willfp.eco.util.formatEco
import com.willfp.eco.util.lineWrap
import com.willfp.eco.util.savedDisplayName
import com.mystipixel.royallevels.NumberInjectable
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.SkullMeta
import java.time.Duration
import java.util.UUID
import kotlin.math.floor

/**
 * The level menus, built from config.yml the way EcoSkills builds its own:
 * gui (the main menu), level-gui (the level road) and tracks-gui (one menu per group).
 * Rebuilt on every reload.
 */
object Menus {

    @Volatile
    private var main: Menu? = null

    @Volatile
    private var levelRoad: Menu? = null

    @Volatile
    private var groupMenus: Map<String, Menu> = emptyMap()

    @Volatile
    private var infoCache = newCache()

    private fun newCache() = EcoCache.builder<UUID, ItemStack>()
        .expireAfterWrite(Duration.ofMillis(plugin.configYml.getInt("gui.cache-ttl").toLong().coerceAtLeast(0)))
        .build()

    fun reload() {
        infoCache = newCache()
        levelRoad = buildLevelRoad()
        groupMenus = Groups.values().associate { it.id to buildGroupMenu(it) }
        main = buildMain()
    }

    fun openMain(player: Player) {
        main?.open(player)
    }

    fun openLevelRoad(player: Player) {
        levelRoad?.open(player)
    }

    fun openGroup(player: Player, group: Group) {
        groupMenus[group.id]?.open(player)
    }

    // ---- main menu (gui) ----

    private fun buildMain(): Menu {
        val config = plugin.configYml
        return menu(config.getInt("gui.rows")) {
            title = plugin.langYml.getString("menu.title").formatEco()

            setMask(config, "gui")

            addComponent(PlayerInfoIcon(config.getSubsection("gui.player-info")))

            for (group in Groups.values()) {
                if (group.hidden) {
                    continue
                }
                addComponent(GroupIcon(group))
            }

            addComponent(closeButton(config.getSubsection("gui.close")))

            addCustomSlots(config, "gui")
        }
    }

    private class PlayerInfoIcon(config: Config) : PositionedComponent {
        override val isEnabled = config.getBoolOrNull("enabled") ?: true

        private val slot = slot({ player, _ ->
            infoCache.get(player.uniqueId) {
                SkullBuilder()
                    .setDisplayName(config.getString("name").replace("%player%", player.savedDisplayName)
                        .formatEco(player, true))
                    .addLoreLines(config.getFormattedStrings("lore", placeholderContext(player = player)))
                    .build()
                    .apply {
                        val meta = itemMeta as SkullMeta
                        meta.owningPlayer = player
                        itemMeta = meta
                    }
            }
        }) {
            onLeftClick { player, _, _, _ -> openLevelRoad(player) }
        }

        override val locations = config.getSlotLocations()

        override fun getSlotAt(row: Int, column: Int) = slot
    }

    private class GroupIcon(private val group: Group) : PositionedComponent {
        private val item = Items.lookup(group.config.getString("gui.icon")).item

        private val slot = slot({ player, _ ->
            val tracks = group.tracks
            val earned = tracks.sumOf { it.ladder.xpAt(it.tierOf(LevelService.trackValue(player, it))) }
            val total = tracks.sumOf { it.ladder.totalXp() }
            val lore = group.config.getStrings("gui.lore").map {
                it.replace("%xp_earned%", earned.pretty())
                    .replace("%xp_total%", total.pretty())
                    .formatEco(placeholderContext(player = player))
            }
            ItemStackBuilder(item.clone())
                .setDisplayName(group.name)
                .addLoreLines(lore)
                .build()
        }) {
            onLeftClick { player, _, _, _ -> openGroup(player, group) }
        }

        override val locations = group.config.getSlotLocations("gui.position")

        override fun getSlotAt(row: Int, column: Int) = slot
    }

    // ---- level road (level-gui) ----

    private fun buildLevelRoad(): Menu {
        val config = plugin.configYml
        val component = LevelRoad()
        val sound = PlayableSound.create(config.getSubsection("level-gui.page-change-sound"))
        val prevPath = "level-gui.progression-slots.prev-page"
        val nextPath = "level-gui.progression-slots.next-page"

        return menu(config.getInt("level-gui.rows")) {
            title = config.getString("level-gui.title").formatEco()

            maxPages(component.pages)

            setMask(config, "level-gui")

            addComponent(1, 1, component)

            defaultPage { component.getPageOf(LevelService.level(it) + 1).coerceIn(1, component.pages) }

            // on the first page, the previous-page button goes back to the main menu
            addComponent(
                ConfigButton(config.getSubsection(prevPath), defaultItem = "arrow", layer = MenuLayer.LOWER) { player, _, _, _ ->
                    openMain(player)
                }
            )

            addPageChanger(config, prevPath, PageChanger.Direction.BACKWARDS, sound)
            addPageChanger(config, nextPath, PageChanger.Direction.FORWARDS, sound)

            addComponent(closeButton(config.getSubsection("level-gui.progression-slots.close")))

            addCustomSlots(config, "level-gui")
        }
    }

    private class LevelRoad : LevelComponent() {
        override val pattern: List<String> = plugin.configYml.getStrings("level-gui.progression-slots.pattern")
        override val maxLevel: Int = LevelSettings.displayMaxLevel()

        override fun getLevelItem(player: Player, menu: Menu, level: Int, levelState: LevelState): ItemStack {
            val path = "level-gui.progression-slots.${levelState.key}"
            val config = plugin.configYml
            val (current, required) = LevelService.displayProgress(player)
            fun String.progress(): String = this
                .replace("%percentage_progress%",
                    if (required.isInfinite() || required <= 0) "100" else (current / required * 100).coerceIn(0.0, 100.0).pretty())
                .replace("%current_xp%", current.pretty())
                .replace("%required_xp%", required.pretty())
                .replace("%level_xp%", LevelSettings.snapshot.table.costOf(level).pretty())

            val amount = runCatching {
                floor(evaluateExpression(config.getString("level-gui.progression-slots.item-amount"),
                    placeholderContext(injectable = NumberInjectable("level" to level)))).toInt()
            }.getOrDefault(1).coerceIn(1, 64)

            return ItemStackBuilder(Items.lookup(config.getString("$path.item")))
                .setDisplayName(LevelService.levelLines(listOf(config.getString("$path.name").progress()), player, level)[0])
                .addLoreLines(
                    LevelService.levelLines(config.getStrings("$path.lore").map { it.progress() }, player, level)
                        .lineWrap(plugin.configYml.getIntOrNull("tracks-gui.track-icon.line-wrap") ?: 32, true)
                )
                .setAmount(amount)
                .build()
        }

        // the level being worked on is "in progress", not the level already reached
        override fun getLevelState(player: Player, level: Int): LevelState =
            LevelState.of(level, LevelService.level(player))
    }

    // ---- one menu per group (tracks-gui) ----

    private const val ORDER = "123456789abcdefghijklmnopqrstuvwxyz"

    /** tracks-gui.track-slots.pattern as slots in fill order. */
    private fun fillSlots(): List<Pair<Int, Int>> {
        val slots = mutableListOf<Triple<Int, Int, Int>>()
        plugin.configYml.getStrings("tracks-gui.track-slots.pattern").forEachIndexed { row, line ->
            line.forEachIndexed { column, char ->
                val index = ORDER.indexOf(char.lowercaseChar())
                if (char != '0' && index >= 0) {
                    slots += Triple(index, row + 1, column + 1)
                }
            }
        }
        return slots.sortedBy { it.first }.map { it.second to it.third }
    }

    /** Places tracks: fixed gui.position first, then the rest fill the track slots in order, page by page. */
    private fun layout(group: Group): Map<Int, Map<Pair<Int, Int>, Track>> {
        val pages = HashMap<Int, MutableMap<Pair<Int, Int>, Track>>()
        val tracks = group.tracks
        for (track in tracks.filter { it.hasPosition }) {
            pages.getOrPut(track.guiPage) { HashMap() }[track.guiRow to track.guiColumn] = track
        }
        val fill = fillSlots()
        val loose = ArrayDeque(tracks.filter { !it.hasPosition })
        if (fill.isEmpty() && loose.isNotEmpty()) {
            plugin.logger.warning("tracks-gui.track-slots.pattern has no slots: ${loose.size} tracks in " +
                    "${group.id} without a gui.position are not shown.")
            return pages
        }
        var page = 1
        while (loose.isNotEmpty()) {
            val taken = pages.getOrPut(page) { HashMap() }
            for (slot in fill) {
                if (loose.isEmpty()) break
                if (slot !in taken) {
                    taken[slot] = loose.removeFirst()
                }
            }
            page++
        }
        return pages
    }

    private fun buildGroupMenu(group: Group): Menu {
        val config = plugin.configYml
        val pages = layout(group)
        val maxPage = (pages.keys.maxOrNull() ?: 1).coerceAtLeast(1)
        val sound = PlayableSound.create(config.getSubsection("tracks-gui.page-change-sound"))

        return menu(config.getInt("tracks-gui.rows")) {
            title = config.getString("tracks-gui.title").replace("%group%", group.name).formatEco()

            maxPages(maxPage)

            // a page covers every slot of the layers under it, so the background and custom slots go on
            // each page, and the buttons sit on the top layer above the pages
            addComponent(
                ConfigButton(config.getSubsection("tracks-gui.back"), defaultItem = "arrow", layer = MenuLayer.TOP) { player, _, _, _ ->
                    openMain(player)
                }
            )

            addPageChanger(config, "tracks-gui.prev-page", PageChanger.Direction.BACKWARDS, sound)
            addPageChanger(config, "tracks-gui.next-page", PageChanger.Direction.FORWARDS, sound)

            addComponent(closeButton(config.getSubsection("tracks-gui.close"), layer = MenuLayer.TOP))

            for (page in 1..maxPage) {
                val slots = pages[page].orEmpty()
                addPage(page) {
                    setMask(config, "tracks-gui")
                    addCustomSlots(config, "tracks-gui")
                    for ((position, track) in slots) {
                        setSlot(position.first, position.second, trackSlot(track))
                    }
                }
            }
        }
    }

    private fun trackSlot(track: Track): Slot = slot({ player, _ ->
        val config = plugin.configYml
        val tier = track.tierOf(LevelService.trackValue(player, track))
        if (track.hideBeforeTier1 && tier == 0) {
            ItemStackBuilder(Items.lookup(config.getString("tracks-gui.hidden-track-icon.item")))
                .setDisplayName(config.getString("tracks-gui.hidden-track-icon.name").formatEco(player, true))
                .addLoreLines(config.getStrings("tracks-gui.hidden-track-icon.lore").formatEco(placeholderContext(player = player)))
                .build()
        } else {
            val name = track.addPlaceholdersInto(listOf(config.getString("tracks-gui.track-icon.name")), player)[0]
            val lore = track.addPlaceholdersInto(config.getStrings("tracks-gui.track-icon.lore"), player)
            ItemStackBuilder(track.icon.item.clone())
                .setDisplayName(name.formatEco(player, true))
                .addLoreLines(lore.formatEco(placeholderContext(player = player)).lineWrap(
                    config.getInt("tracks-gui.track-icon.line-wrap"), true))
                .build()
        }
    })
}
