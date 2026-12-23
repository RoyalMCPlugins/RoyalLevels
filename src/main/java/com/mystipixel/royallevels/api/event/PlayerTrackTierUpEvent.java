package com.mystipixel.royallevels.api.event;

import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;
import org.jetbrains.annotations.NotNull;

/** Fired once for each tier a player reaches on a track, after it is saved. */
public final class PlayerTrackTierUpEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String track;
    private final int tier;

    public PlayerTrackTierUpEvent(@NotNull Player player, @NotNull String track, int tier) {
        super(player);
        this.track = track;
        this.tier = tier;
    }

    public String getTrack() {
        return track;
    }

    public int getTier() {
        return tier;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
