package com.mystipixel.royallevels.core;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PlaceholderPluginsTest {

    @Test
    void namesThePluginsBehindAValue() {
        assertEquals(Set.of("EcoCollections"), PlaceholderPlugins.of("%ecocollections_wheat%"));
        assertEquals(Set.of("EcoSkills", "RoyalSkyblock"),
                PlaceholderPlugins.of("%ecoskills_mining% + %RoyalSkyblock_level%"));
        assertEquals(Set.of(), PlaceholderPlugins.of("%player_level% * 2"));
    }
}
