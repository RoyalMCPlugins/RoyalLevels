package com.mystipixel.royallevels.generate;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Writes track files for what the other plugins on the server have: a track for every EcoSkills skill, every
 * EcoCollections collection and so on. It only ever adds files. Something a track already watches gets no second
 * one, whatever that track is called, because it would pay its level XP twice.
 */
public final class TrackGenerator {

    /** What tracks can be written for. */
    public enum Source {
        SKILLS("5 * ceil(%tier% / 10)"),
        COLLECTIONS("4"),
        JOBS("2"),
        PETS("1"),
        MINIONS("2"),
        ISLAND("5"),
        BANK("10"),
        SACKS("5"),
        CONTESTS("5"),
        GARDEN("5"),
        GARDEN_MILESTONES("1");

        /** The tier-xp used when config.yml has none for this source. */
        public final String defaultTierXp;

        Source(String defaultTierXp) {
            this.defaultTierXp = defaultTierXp;
        }

        public String id() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }

        public static Source byId(String id) {
            for (Source source : values()) {
                if (source.id().equalsIgnoreCase(id)) {
                    return source;
                }
            }
            return null;
        }
    }

    /** The name {@code installed} is asked for: RoyalGarden is not a plugin but an extension of RoyalSkyblock. */
    public static final String GARDEN_PLUGIN = "RoyalGarden";

    /** What {@code installed} is asked for to learn whether RoyalContests counts per RoyalSkyblock profile. */
    public static final String CONTESTS_PER_PROFILE = "RoyalContests per profile";

    /**
     * @param written  track files written, by source; a source with nothing to write is there with 0
     * @param groups   ids of the group files written
     * @param existing how many things already had a track
     * @param leftOut  what got no track and why, as lines for the console
     */
    public record Result(Map<Source, Integer> written, List<String> groups, int existing, List<String> leftOut) {

        public int total() {
            return written.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    /** A track file that could not be read, so what it watches is not known. */
    public static final class UnreadableTrackException extends Exception {
        UnreadableTrackException(String file) {
            super(file);
        }
    }

    private static final Pattern ID = Pattern.compile("[a-z0-9_]+");
    private static final Pattern PLACEHOLDER = Pattern.compile("%[^%\\s]+%");

    // a formula with no max-level has no last level; a track needs one
    private static final int UNLIMITED_LEVELS = 100;

    private static final int[][] GROUP_SPOTS = {
            {3, 3}, {3, 5}, {3, 7}, {4, 4}, {4, 6}, {3, 4}, {3, 6}, {4, 3}, {4, 5}, {4, 7}};

    private final Path plugins;
    private final Path data;
    private final Predicate<String> installed;
    private final Function<Source, String> tierXp;

    private final Set<String> trackIds = new HashSet<>();
    private final Set<String> watched = new HashSet<>();
    private final Set<String> upgradesCounted = new HashSet<>();
    private final Map<Source, Integer> written = new LinkedHashMap<>();
    private final List<String> groupsWritten = new ArrayList<>();
    private final List<String> leftOut = new ArrayList<>();
    private final List<String> lentPets = new ArrayList<>();
    private int existing;

    /**
     * @param plugins   the server's plugins folder
     * @param data      RoyalLevels' own folder
     * @param installed whether a plugin is running on this server
     * @param tierXp    the tier-xp to write for a source: a number, or an expression with %tier%
     */
    public TrackGenerator(File plugins, File data, Predicate<String> installed, Function<Source, String> tierXp) {
        this.plugins = plugins.toPath();
        this.data = data.toPath();
        this.installed = installed;
        this.tierXp = tierXp;
    }

    /** The sources this server has the plugin for. */
    public List<Source> available() {
        List<Source> out = new ArrayList<>();
        for (Source source : Source.values()) {
            if (isAvailable(source)) {
                out.add(source);
            }
        }
        return out;
    }

    private boolean isAvailable(Source source) {
        return switch (source) {
            case SKILLS -> installed.test("EcoSkills");
            case COLLECTIONS -> installed.test("EcoCollections");
            case JOBS -> installed.test("EcoJobs");
            case PETS -> installed.test("EcoPets");
            case MINIONS -> installed.test("EcoMinions");
            case ISLAND -> installed.test("RoyalSkyblock");
            case BANK -> installed.test("RoyalBank") || installed.test("RoyalSkyblock");
            case SACKS -> installed.test("RoyalSacks");
            // where contests count per player, every new profile would be paid for the old ones
            case CONTESTS -> installed.test("RoyalContests")
                    && (!installed.test("RoyalSkyblock") || installed.test(CONTESTS_PER_PROFILE));
            case GARDEN, GARDEN_MILESTONES -> installed.test(GARDEN_PLUGIN);
        };
    }

    /** Writes the missing tracks of the given sources. Use a new generator for every run. */
    public Result generate(Collection<Source> sources) throws IOException, UnreadableTrackException {
        readExistingTracks();
        for (Source source : sources) {
            if (!isAvailable(source)) {
                continue;
            }
            written.put(source, 0);
            switch (source) {
                case SKILLS -> levelled(source, "EcoSkills/skills", "skill", "ecoskills", "level_up_skill",
                        "xp-requirements", "gui.icon", "&b", "diamond_sword");
                case JOBS -> levelled(source, "EcoJobs/jobs", "job", "ecojobs", "level_up_job",
                        "level-xp-requirements", "icon", "&e", "iron_pickaxe");
                case PETS -> levelled(source, "EcoPets/pets", "pet", "ecopets", "level_up_pet",
                        "level-xp-requirements", "icon", "&d", "bone");
                case COLLECTIONS -> collections();
                case MINIONS -> minions();
                case ISLAND -> track(source, "island_level", "&aIsland Level", "grass_block",
                        "Raise your island level to progress.", "%royalskyblock_level%", null,
                        List.of("tier-formula: \"%tier% * 10\"", "max-tier: 50"));
                case BANK -> bank();
                case SACKS -> sacks();
                case CONTESTS -> contests();
                case GARDEN -> garden();
                case GARDEN_MILESTONES -> gardenMilestones();
            }
        }
        if (!lentPets.isEmpty()) {
            leftOut.add("pets that can be withdrawn as an item keep their level in it, so one pet could pay every player "
                    + "who holds it: " + String.join(", ", lentPets));
        }
        return new Result(written, groupsWritten, existing, leftOut);
    }

    // ---- what is there already ----

    private void readExistingTracks() throws IOException, UnreadableTrackException {
        for (Path file : ymlFiles(data.resolve("tracks"))) {
            trackIds.add(id(file));
            YamlConfiguration track = new YamlConfiguration();
            try {
                track.loadFromString(Files.readString(file));
            } catch (InvalidConfigurationException e) {
                throw new UnreadableTrackException(data.relativize(file).toString().replace('\\', '/'));
            }
            var placeholders = PLACEHOLDER.matcher(track.getString("value", ""));
            while (placeholders.find()) {
                String placeholder = placeholders.group().toLowerCase(Locale.ROOT);
                watched.add(placeholder);
                // other names for the same number
                watched.add(placeholder.replaceFirst("^(%eco(?:jobs|pets)_.+)_level%$", "$1%")
                        .replaceFirst("^%royalskyblock_level_raw%$", "%royalskyblock_level%"));
            }
            for (Map<?, ?> method : track.getMapList("count-methods")) {
                if ("minion_upgrade".equals(method.get("trigger")) && method.get("filters") instanceof Map<?, ?> filters) {
                    Object text = filters.get("text");
                    for (Object value : text instanceof List<?> list ? list : text == null ? List.of() : List.of(text)) {
                        upgradesCounted.add(String.valueOf(value));
                    }
                }
            }
        }
    }

    // ---- sources ----

    private void levelled(Source source, String folder, String prefix, String placeholder, String trigger,
                          String requirements, String iconKey, String colour, String defaultIcon) throws IOException {
        for (Path file : ymlFiles(plugins.resolve(folder))) {
            YamlConfiguration config = load(file);
            if (config == null) {
                continue;
            }
            String id = id(file);
            // jobs and pets begin at level 1, so their list starts with the cost of level 2
            boolean fromOne = source != Source.SKILLS;
            int listed = config.getList(requirements, List.of()).size();
            int levels;
            if (listed == 0 || config.contains("xp-formula")) {
                levels = config.getInt("max-level", UNLIMITED_LEVELS);
            } else {
                levels = Math.min(fromOne ? listed + 1 : listed, config.getInt("max-level", Integer.MAX_VALUE));
            }
            if (source == Source.PETS && config.getBoolean("spawn-egg.withdrawable")) {
                lentPets.add(id);
                continue;
            }
            track(source, prefix + "_" + id, name(config.getString("name"), id, colour),
                    config.getString(iconKey, defaultIcon), "Level this up to progress.",
                    "%" + placeholder + "_" + id + "%", trigger,
                    // anyone can join a job, but a pet has to be found
                    source == Source.JOBS ? pastTheFirst(levels) : everyLevel(levels));
        }
    }

    private void collections() throws IOException {
        for (Path file : ymlFiles(plugins.resolve("EcoCollections/collections"))) {
            YamlConfiguration config = load(file);
            if (config == null) {
                continue;
            }
            String id = id(file);
            int tiers = config.contains("tier-formula") ? config.getInt("max-tier")
                    : config.getList("tier-requirements", List.of()).size();
            track(Source.COLLECTIONS, "collection_" + id, name(config.getString("name"), id, "&6"),
                    config.getString("gui.icon", "chest"), "Collect more of this to progress.",
                    "%ecocollections_" + id + "%", "tier_up_collection", everyLevel(tiers));
        }
    }

    /**
     * EcoMinions has no placeholder for a minion's tier, so these count minion_upgrade, whose text is the upgrade
     * and whose value is the tier bought. A pack that keeps its tier upgrades in upgrades/tiers has them there;
     * otherwise every upgrade with tiers gets a track.
     */
    private void minions() throws IOException {
        Path upgrades = plugins.resolve("EcoMinions/upgrades");
        List<Path> files = ymlFiles(upgrades.resolve("tiers"));
        if (files.isEmpty()) {
            files = ymlFiles(upgrades);
        }
        for (Path file : files) {
            YamlConfiguration config = load(file);
            if (config == null) {
                continue;
            }
            String id = id(file);
            ConfigurationSection tiers = config.getConfigurationSection("tiers");
            if (tiers == null) {
                continue;
            }
            if (upgradesCounted.contains(id)) {
                existing++;
                continue;
            }
            String minion = id.startsWith("tier_") ? id.substring("tier_".length()) : id;
            write(Source.MINIONS, "minion_" + minion, name(minionName(minion, config), minion, "&e"),
                    config.getString("display.icon", "hopper"), "Upgrade this minion to progress.", true,
                    List.of("count-methods:",
                            "  - trigger: minion_upgrade",
                            "    multiplier: 1",
                            "    filters:",
                            "      text:",
                            "        - " + quote(id),
                            "count-type: highest"),
                    everyLevel(tiers.getKeys(false).size()));
        }
    }

    private String minionName(String minion, YamlConfiguration upgrade) throws IOException {
        for (Path file : ymlFiles(plugins.resolve("EcoMinions/minions"))) {
            if (id(file).equals(minion)) {
                YamlConfiguration config = load(file);
                return config == null ? null : config.getString("name");
            }
        }
        return upgrade.getString("name");
    }

    private void bank() throws IOException {
        // RoyalBank has one account per player, RoyalSkyblock's bank one per profile
        boolean own = !installed.test("RoyalSkyblock");
        Path file = plugins.resolve(own ? "RoyalBank/config.yml" : "RoyalSkyblock/bank.yml");
        YamlConfiguration config = Files.isRegularFile(file) ? load(file) : null;
        ConfigurationSection levels = config == null ? null : config.getConfigurationSection("levels");
        if (levels != null) {
            track(Source.BANK, "bank_level", "&6Bank Level", "gold_ingot", "Upgrade your bank to progress.",
                    own ? "%royalbank_level%" : "%royalskyblock_bank_level%", null,
                    pastTheFirst(levels.getKeys(false).size()));
        }
    }

    private void sacks() throws IOException {
        for (Path file : ymlFiles(plugins.resolve("RoyalSacks/sacks"))) {
            YamlConfiguration config = load(file);
            ConfigurationSection tiers = config == null ? null : config.getConfigurationSection("tiers");
            if (tiers == null) {
                continue;
            }
            String id = id(file);
            List<String> sizes = List.copyOf(tiers.getKeys(false));
            // a first size with no cost is free for everyone
            boolean free = !sizes.isEmpty() && !tiers.contains(sizes.getFirst() + ".cost");
            track(Source.SACKS, "sack_" + id, name(config.getString("display"), id, "&a"),
                    config.getString("icon", "bundle"), "Upgrade this sack to progress.",
                    "%royalsacks_tier_" + id + "%", null, free ? pastTheFirst(sizes.size()) : everyLevel(sizes.size()));
        }
    }

    private void contests() throws IOException {
        YamlConfiguration config = load(plugins.resolve("RoyalContests/crops.yml"));
        ConfigurationSection crops = config == null ? null : config.getConfigurationSection("crops");
        if (crops == null) {
            return;
        }
        for (String crop : crops.getKeys(false)) {
            String name = crops.getString(crop + ".display-name");
            track(Source.CONTESTS, "contest_" + crop.replace('-', '_'),
                    name(name == null ? null : name + " Contests", crop + "_contests", "&e"),
                    crops.getString(crop + ".icon", "wheat"), "Take part in contests to progress.",
                    "%royalcontests_contests_" + crop + "%", null, amounts(1, 5, 10, 25, 50));
        }
    }

    private void garden() throws IOException {
        YamlConfiguration levels = gardenFile("levels.yml");
        // with levels off, RoyalGarden tells everyone they are at the highest one
        if (levels != null && levels.getBoolean("enabled", true)) {
            List<?> amounts = levels.getList("xp.amounts", List.of());
            int highest = amounts.isEmpty() ? levels.getInt("max-level", 15) : increasing(amounts) + 1;
            track(Source.GARDEN, "garden_level", "&2Garden Level", "wheat", "Raise your Garden level to progress.",
                    "%royalgarden_level%", "garden_level_up", pastTheFirst(highest));
        }
        YamlConfiguration visitors = gardenFile("visitors.yml");
        if (visitors != null && visitors.getBoolean("enabled", true)) {
            track(Source.GARDEN, "garden_visitors", "&2Garden Visitors", "villager_spawn_egg",
                    "Serve visitors in your Garden to progress.", "%royalgarden_visitors_served%",
                    "garden_visitor_served", amounts(1, 10, 25, 50, 100, 250, 500, 1000));
        }
    }

    private void gardenMilestones() throws IOException {
        YamlConfiguration config = gardenFile("milestones.yml");
        ConfigurationSection crops = config == null || !config.getBoolean("enabled", true) ? null
                : config.getConfigurationSection("crops");
        if (crops == null) {
            return;
        }
        for (String key : crops.getKeys(false)) {
            String crop = key.toLowerCase(Locale.ROOT);
            int tiers = milestoneTiers(crops.getConfigurationSection(key + ".tiers"));
            if (tiers == 0) {
                tiers = milestoneTiers(config.getConfigurationSection("default-tiers"));
            }
            String name = crops.getString(key + ".display-name");
            track(Source.GARDEN_MILESTONES, "garden_milestone_" + crop.replace('-', '_'),
                    name(name == null ? null : name + " Milestones", crop + "_milestones", "&2"),
                    crops.getString(key + ".icon", "wheat"), "Harvest this crop in your Garden to progress.",
                    "%royalgarden_milestone_" + crop + "_tier%", "garden_milestone", everyLevel(tiers));
        }
    }

    /** How many tiers RoyalGarden makes of a {@code tiers} section: a list of totals, or a curve. */
    private static int milestoneTiers(ConfigurationSection section) {
        if (section == null) {
            return 0;
        }
        List<?> amounts = section.getList("amounts", List.of());
        return amounts.isEmpty() ? section.getInt("count", 25) : increasing(amounts);
    }

    /** RoyalGarden leaves out a total that is not above the one before it. */
    private static int increasing(List<?> amounts) {
        int count = 0;
        long previous = 0;
        for (Object amount : amounts) {
            if (amount instanceof Number number && number.longValue() > previous) {
                previous = number.longValue();
                count++;
            }
        }
        return count;
    }

    private YamlConfiguration gardenFile(String name) {
        Path file = plugins.resolve("RoyalSkyblock/extensions/RoyalGarden").resolve(name);
        return Files.isRegularFile(file) ? load(file) : null;
    }

    // ---- tiers ----

    private static List<String> everyLevel(int levels) {
        return levels < 1 ? List.of() : List.of("tier-formula: \"%tier%\"", "max-tier: " + levels);
    }

    /** For something everyone has at level 1: reaching level 2 is tier 1. */
    private static List<String> pastTheFirst(int levels) {
        return levels < 2 ? List.of() : List.of("tier-formula: \"%tier% + 1\"", "max-tier: " + (levels - 1));
    }

    private static List<String> amounts(int... amounts) {
        List<String> out = new ArrayList<>();
        out.add("tier-requirements:");
        for (int amount : amounts) {
            out.add("  - " + amount);
        }
        return out;
    }

    // ---- files ----

    private void track(Source source, String id, String name, String icon, String description, String value,
                       String trigger, List<String> tiers) throws IOException {
        if (watched.contains(value.toLowerCase(Locale.ROOT))) {
            existing++;
            return;
        }
        List<String> reading = new ArrayList<>();
        reading.add("value: " + quote(value));
        if (trigger != null) {
            reading.add("update-triggers:");
            reading.add("  - " + trigger);
        }
        write(source, id, name, icon, description, false, reading, tiers);
    }

    private void write(Source source, String id, String name, String icon, String description, boolean hidden,
                       List<String> reading, List<String> tiers) throws IOException {
        if (tiers.isEmpty() || !ID.matcher(id).matches()) {
            return;
        }
        if (!trackIds.add(id)) {
            existing++;
            return;
        }
        String group = group(source);
        String xp = tierXp.apply(source);
        if (xp == null || xp.isBlank()) {
            xp = source.defaultTierXp;
        }
        List<String> out = new ArrayList<>();
        out.add("name: " + quote(name));
        out.add("group: " + group);
        if (hidden) {
            out.add("hide-before-tier-1: true");
        }
        out.addAll(List.of("",
                "description:",
                "  - " + quote("&7" + description),
                "  - \"&7Tier: &e%tier%&7/&e%max_tier%\"",
                "  - \"&7Level XP earned: &e%xp_earned%&7/&e%xp_total%\"",
                "",
                "gui:",
                "  icon: " + quote(icon),
                "  lore:",
                "    - \"%description%\"",
                ""));
        out.addAll(reading);
        out.add("");
        out.addAll(tiers);
        out.addAll(List.of("",
                "tier-xp: " + (xp.matches("\\d+(\\.\\d+)?") ? xp : quote(xp)),
                "",
                "tier-up-effects: [ ]",
                "completion-effects: [ ]",
                "conditions: [ ]"));
        writeNew(data.resolve("tracks").resolve(group).resolve(id + ".yml"), out);
        written.merge(source, 1, Integer::sum);
    }

    /** The group the source's tracks go in, written first if the server does not have it. */
    private String group(Source source) throws IOException {
        String id = switch (source) {
            case SKILLS, COLLECTIONS, JOBS, PETS, MINIONS, GARDEN -> source.id();
            case GARDEN_MILESTONES -> Source.GARDEN.id();
            default -> "progress";
        };
        List<Path> files = ymlFiles(data.resolve("groups"));
        if (files.stream().anyMatch(file -> id(file).equals(id))) {
            return id;
        }
        List<String> look = switch (source) {
            case SKILLS -> List.of("&aSkills", "diamond_pickaxe", "&7Level up your skills.");
            case COLLECTIONS -> List.of("&eCollections", "chest", "&7Gather items for your collections.");
            case JOBS -> List.of("&6Jobs", "iron_pickaxe", "&7Level up your jobs.");
            case PETS -> List.of("&dPets", "bone", "&7Level up your pets.");
            case MINIONS -> List.of("&bMinions", "hopper", "&7Unlock new minion tiers.");
            case GARDEN, GARDEN_MILESTONES -> List.of("&2Garden", "wheat", "&7Grow your Garden.");
            default -> List.of("&dProgress", "experience_bottle", "&7Everything else you have done.");
        };
        List<String> out = new ArrayList<>(List.of(
                "name: " + quote(look.get(0)),
                "gui:",
                "  icon: " + look.get(1)));
        int[] spot = freeSpot(files);
        if (spot != null) {
            out.addAll(List.of("  position:", "    row: " + spot[0], "    column: " + spot[1]));
        }
        out.addAll(List.of(
                "  lore:",
                "    - " + quote(look.get(2)),
                "    - \"\"",
                "    - \"&fLevel XP: &e%xp_earned%&7/&e%xp_total%\"",
                "    - \"\"",
                "    - \"&8Click to view tracks\""));
        writeNew(data.resolve("groups").resolve(id + ".yml"), out);
        groupsWritten.add(id);
        return id;
    }

    private int[] freeSpot(List<Path> groups) {
        Set<String> taken = new HashSet<>();
        for (Path file : groups) {
            YamlConfiguration group = load(file);
            if (group != null) {
                taken.add(group.getInt("gui.position.row") + ":" + group.getInt("gui.position.column"));
            }
        }
        for (int[] spot : GROUP_SPOTS) {
            if (!taken.contains(spot[0] + ":" + spot[1])) {
                return spot;
            }
        }
        return null;
    }

    private static void writeNew(Path file, List<String> lines) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, String.join("\n", lines) + "\n", java.nio.file.StandardOpenOption.CREATE_NEW,
                java.nio.file.StandardOpenOption.WRITE);
    }

    /** Null, with a line for the console, when the file cannot be read. */
    private YamlConfiguration load(Path file) {
        YamlConfiguration config = new YamlConfiguration();
        try {
            config.loadFromString(Files.readString(file));
            return config;
        } catch (IOException | InvalidConfigurationException e) {
            leftOut.add(plugins.relativize(file).toString().replace('\\', '/') + " could not be read");
            return null;
        }
    }

    /** Every config in a folder and its subfolders, sorted. Files starting with _ are examples. */
    private static List<Path> ymlFiles(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.walk(folder)) {
            return files.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".yml"))
                    .filter(file -> !file.getFileName().toString().startsWith("_"))
                    .sorted()
                    .toList();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static String id(Path file) {
        String name = file.getFileName().toString();
        return name.substring(0, name.length() - ".yml".length());
    }

    /** The name the other plugin shows, in the source's colour unless it brings its own. */
    private static String name(String name, String id, String colour) {
        if (name == null || name.isBlank()) {
            StringBuilder words = new StringBuilder(colour);
            for (String word : id.split("[_-]+")) {
                if (!word.isEmpty()) {
                    words.append(words.length() > colour.length() ? " " : "")
                            .append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
                }
            }
            return words.toString();
        }
        return name.startsWith("&") || name.startsWith("<") || name.startsWith("§") ? name : colour + name;
    }

    private static String quote(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\"";
    }
}
