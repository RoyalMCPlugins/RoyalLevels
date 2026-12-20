package com.mystipixel.royallevels.groups

import com.mystipixel.royallevels.tracks.Track
import com.mystipixel.royallevels.tracks.Tracks
import com.willfp.eco.core.config.interfaces.Config
import com.willfp.eco.core.registry.KRegistrable

/** A page of tracks in the level menu, from groups/<id>.yml. The same file as an EcoCollections group. */
class Group(
    override val id: String,
    val config: Config
) : KRegistrable {
    val name: String = config.getFormattedString("name")

    val hidden: Boolean = config.getBool("gui.hidden")

    /** The tracks in this group, in file order (tracks are loaded sorted by id). */
    val tracks: List<Track>
        get() = Tracks.values().filter { it.groupId == id }.sortedBy { it.id }
}
