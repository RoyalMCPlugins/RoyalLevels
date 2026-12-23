package com.mystipixel.royallevels.api.event;

import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;
import org.jetbrains.annotations.NotNull;

/**
 * Fired once for each level a player reaches, after it is saved. {@link #isCatchUp()} is true when the
 * level came with several others at once (first join, a new track file), when no chat message is sent.
 */
public final class PlayerLevelUpEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final int level;
    private final boolean catchUp;

    public PlayerLevelUpEvent(@NotNull Player player, int level, boolean catchUp) {
        super(player);
        this.level = level;
        this.catchUp = catchUp;
    }

    public int getLevel() {
        return level;
    }

    public boolean isCatchUp() {
        return catchUp;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
