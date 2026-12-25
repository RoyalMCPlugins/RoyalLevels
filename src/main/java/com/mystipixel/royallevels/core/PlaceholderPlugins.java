package com.mystipixel.royallevels.core;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Which plugins the placeholders in a track's value come from. */
public final class PlaceholderPlugins {

    // their placeholders all begin with the name of the plugin
    private static final List<String> KNOWN = List.of("EcoSkills", "EcoCollections", "EcoJobs", "EcoPets",
            "RoyalSkyblock", "RoyalBank", "RoyalSacks", "RoyalContests");

    private PlaceholderPlugins() {
    }

    /** The plugins {@code expression} needs, as far as they are known here. */
    public static Set<String> of(String expression) {
        Set<String> out = new LinkedHashSet<>();
        String value = expression.toLowerCase(Locale.ROOT);
        for (String plugin : KNOWN) {
            if (value.contains("%" + plugin.toLowerCase(Locale.ROOT) + "_")) {
                out.add(plugin);
            }
        }
        return out;
    }
}
