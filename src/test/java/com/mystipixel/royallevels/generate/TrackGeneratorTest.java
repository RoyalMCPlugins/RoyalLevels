package com.mystipixel.royallevels.generate;

import com.mystipixel.royallevels.generate.TrackGenerator.Result;
import com.mystipixel.royallevels.generate.TrackGenerator.Source;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrackGeneratorTest {

    @TempDir
    Path plugins;

    private void file(String path, String content) throws Exception {
        Path file = plugins.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private Result run(Set<String> installed) throws Exception {
        TrackGenerator generator = new TrackGenerator(plugins.toFile(), plugins.resolve("RoyalLevels").toFile(),
                installed::contains, source -> source == Source.COLLECTIONS ? "7" : null);
        return generator.generate(generator.available());
    }

    private YamlConfiguration read(String path) throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(Files.readString(plugins.resolve("RoyalLevels").resolve(path)));
        return config;
    }

    @Test
    void writesATrackForEachSkillAndNothingTwice() throws Exception {
        file("EcoSkills/skills/mining.yml", """
                name: 'The "Miner"'
                gui:
                  icon: player_head texture:abc
                xp-requirements: [ 50, 125, 200 ]
                """);
        file("EcoSkills/skills/farming.yml", "name: \"&aFarming\"\nxp-formula: 5\nmax-level: 60\n");
        file("EcoSkills/skills/endless.yml", "name: Endless\nxp-formula: 5\n");
        file("EcoSkills/skills/_example.yml", "name: Example\nxp-requirements: [ 1 ]\n");

        Result result = run(Set.of("EcoSkills"));
        assertEquals(3, result.total());
        assertEquals(List.of("skills"), result.groups());

        YamlConfiguration mining = read("tracks/skills/skill_mining.yml");
        assertEquals("&bThe \"Miner\"", mining.getString("name"));
        assertEquals("skills", mining.getString("group"));
        assertEquals("player_head texture:abc", mining.getString("gui.icon"));
        assertEquals("%ecoskills_mining%", mining.getString("value"));
        assertEquals(List.of("level_up_skill"), mining.getStringList("update-triggers"));
        assertEquals("%tier%", mining.getString("tier-formula"));
        assertEquals(3, mining.getInt("max-tier"));
        assertEquals("5 * ceil(%tier% / 10)", mining.getString("tier-xp"));
        assertEquals("&aFarming", read("tracks/skills/skill_farming.yml").getString("name"));
        assertEquals(60, read("tracks/skills/skill_farming.yml").getInt("max-tier"));
        assertEquals(100, read("tracks/skills/skill_endless.yml").getInt("max-tier"));
        assertEquals("diamond_pickaxe", read("groups/skills.yml").getString("gui.icon"));

        Result again = run(Set.of("EcoSkills"));
        assertEquals(0, again.total());
        assertEquals(3, again.existing());
        assertTrue(again.groups().isEmpty());
    }

    @Test
    void aTrackThatAlreadyWatchesItCountsWhateverItIsCalled() throws Exception {
        file("EcoSkills/skills/mining.yml", "name: Mining\nxp-requirements: [ 50 ]\n");
        file("EcoCollections/collections/farming/wheat.yml", "name: Wheat\ntier-requirements: [ 50, 100 ]\n");
        file("EcoMinions/upgrades/tiers/tier_oak.yml", "name: Oak\ntiers:\n  1:\n    value: 1\n");
        file("RoyalLevels/tracks/digging.yml", "value: \"%EcoSkills_mining% + 1\"\n");
        file("RoyalLevels/tracks/oaks.yml", """
                count-methods:
                  - trigger: minion_upgrade
                    filters:
                      text: tier_oak
                """);
        Result result = run(Set.of("EcoSkills", "EcoCollections", "EcoMinions"));
        assertEquals(1, result.total());
        assertEquals(2, result.existing());
        assertEquals(7, read("tracks/collections/collection_wheat.yml").getInt("tier-xp"));
        assertEquals(2, read("tracks/collections/collection_wheat.yml").getInt("max-tier"));
    }

    @Test
    void anUnreadableTrackStopsItBeforeAnythingIsWritten() throws Exception {
        file("EcoSkills/skills/mining.yml", "name: Mining\nxp-requirements: [ 50 ]\n");
        file("RoyalLevels/tracks/broken.yml", "value: \"%ecoskills_mining%\n");
        assertThrows(TrackGenerator.UnreadableTrackException.class, () -> run(Set.of("EcoSkills")));
        assertFalse(Files.exists(plugins.resolve("RoyalLevels/tracks/skills")));
    }

    @Test
    void aBrokenFileOfAnotherPluginIsLeftOut() throws Exception {
        file("EcoSkills/skills/mining.yml", "name: \"Mining\n");
        file("EcoSkills/skills/farming.yml", "name: Farming\nxp-requirements: [ 50 ]\n");
        Result result = run(Set.of("EcoSkills"));
        assertEquals(1, result.total());
        assertEquals(1, result.leftOut().size());
        assertTrue(result.leftOut().getFirst().startsWith("EcoSkills/skills/mining.yml"));
    }

    @Test
    void minionUpgradesAreCountedByTheHighestTier() throws Exception {
        file("EcoMinions/upgrades/tiers/tier_oak.yml", "name: Tier\ntiers:\n  1:\n    value: 1\n  2:\n    value: 2\n");
        file("EcoMinions/upgrades/speed.yml", "name: Speed\ntiers:\n  1:\n    value: 1\n");
        file("EcoMinions/minions/foraging/oak.yml", "name: \"&eOak Minion\"\n");
        assertEquals(1, run(Set.of("EcoMinions")).total()); // speed is not a minion tier
        YamlConfiguration oak = read("tracks/minions/minion_oak.yml");
        assertEquals("&eOak Minion", oak.getString("name"));
        assertEquals("highest", oak.getString("count-type"));
        assertEquals("minion_upgrade", oak.getMapList("count-methods").getFirst().get("trigger"));
        assertEquals(2, oak.getInt("max-tier"));
        assertTrue(oak.getBoolean("hide-before-tier-1"));
        assertFalse(oak.contains("value"));
    }

    @Test
    void theFreeFirstLevelOfAPluginPaysNothing() throws Exception {
        file("RoyalSkyblock/bank.yml", "levels:\n  1:\n    name: A\n  2:\n    name: B\n  3:\n    name: C\n");
        file("RoyalBank/config.yml", "levels:\n  1:\n    name: A\n");
        file("RoyalSacks/sacks/mining.yml", "display: \"&7Mining Sack\"\nicon: stone\ntiers:\n  small:\n    capacity: 1\n"
                + "  large:\n    cost:\n      coins: 5\n");
        file("RoyalContests/crops.yml", "crops:\n  wheat:\n    display-name: Wheat\n");
        Result result = run(Set.of("RoyalSkyblock", "RoyalBank", "RoyalSacks", "RoyalContests"));
        assertEquals("%tier% + 1", read("tracks/progress/bank_level.yml").getString("tier-formula"));
        assertEquals(2, read("tracks/progress/bank_level.yml").getInt("max-tier"));
        assertEquals("%royalskyblock_bank_level%", read("tracks/progress/bank_level.yml").getString("value"));
        assertEquals(1, read("tracks/progress/sack_mining.yml").getInt("max-tier"));
        assertEquals("%royalskyblock_level%", read("tracks/progress/island_level.yml").getString("value"));
        // where contests count per player, they would pay again on every new profile
        assertFalse(result.written().containsKey(Source.CONTESTS));
        assertEquals(1, run(Set.of("RoyalSkyblock", "RoyalContests", TrackGenerator.CONTESTS_PER_PROFILE)).written()
                .get(Source.CONTESTS));
        Files.delete(plugins.resolve("RoyalLevels/tracks/progress/contest_wheat.yml"));
        assertEquals(1, run(Set.of("RoyalContests")).total());
    }

    @Test
    void jobsAndPetsBeginAtLevelOne() throws Exception {
        file("EcoJobs/jobs/miner.yml", "name: Miner\nlevel-xp-requirements: [ 50, 100, 150 ]\n");
        file("EcoPets/pets/tiger.yml", "name: Tiger\nlevel-xp-requirements: [ 50, 100, 150 ]\n");
        run(Set.of("EcoJobs", "EcoPets"));
        // four levels each; joining a job is free, getting a pet is not
        assertEquals("%tier% + 1", read("tracks/jobs/job_miner.yml").getString("tier-formula"));
        assertEquals(3, read("tracks/jobs/job_miner.yml").getInt("max-tier"));
        assertEquals("%tier%", read("tracks/pets/pet_tiger.yml").getString("tier-formula"));
        assertEquals(4, read("tracks/pets/pet_tiger.yml").getInt("max-tier"));
    }

    @Test
    void aPetThatCanBeHandedAroundGetsNoTrack() throws Exception {
        file("EcoPets/pets/tiger.yml", "name: Tiger\nlevel-xp-requirements: [ 50 ]\nspawn-egg:\n  withdrawable: true\n");
        file("EcoPets/pets/bear.yml", "name: Bear\nlevel-xp-requirements: [ 50 ]\nspawn-egg:\n  withdrawable: false\n");
        Result result = run(Set.of("EcoPets"));
        assertEquals(1, result.total());
        assertTrue(result.leftOut().getFirst().endsWith("tiger"));
        assertFalse(Files.exists(plugins.resolve("RoyalLevels/tracks/pets/pet_tiger.yml")));
    }

    @Test
    void anotherNameForTheSameNumberCountsAsWatched() throws Exception {
        file("EcoJobs/jobs/miner.yml", "name: Miner\nlevel-xp-requirements: [ 50 ]\n");
        file("RoyalLevels/tracks/mine.yml", "value: \"%ecojobs_miner_level%\"\n");
        file("RoyalLevels/tracks/isle.yml", "value: \"%royalskyblock_level_raw%\"\n");
        assertEquals(0, run(Set.of("EcoJobs", "RoyalSkyblock")).total());
    }

    @Test
    void theMaxLevelCapsAListOfRequirements() throws Exception {
        file("EcoSkills/skills/mining.yml", "name: Mining\nxp-requirements: [ 1, 2, 3, 4 ]\nmax-level: 2\n");
        run(Set.of("EcoSkills"));
        assertEquals(2, read("tracks/skills/skill_mining.yml").getInt("max-tier"));
    }

    private static final String GARDEN = "RoyalSkyblock/extensions/RoyalGarden/";

    @Test
    void aGardenGetsItsLevelVisitorsAndAMilestoneTrackForEachCrop() throws Exception {
        file(GARDEN + "levels.yml", "enabled: true\nmax-level: 15\nxp:\n  first: 50\n");
        file(GARDEN + "visitors.yml", "enabled: true\n");
        file(GARDEN + "milestones.yml", """
                default-tiers:
                  first: 30
                  count: 30
                crops:
                  wheat:
                    display-name: "Wheat"
                    icon: wheat
                  sugar-cane:
                    tiers:
                      amounts: [ 10, 10, 50, 100 ]
                """);
        Result result = run(Set.of("RoyalGarden"));
        assertEquals(2, result.written().get(Source.GARDEN));
        assertEquals(2, result.written().get(Source.GARDEN_MILESTONES));
        assertEquals(List.of("garden"), result.groups());
        YamlConfiguration level = read("tracks/garden/garden_level.yml");
        assertEquals("%royalgarden_level%", level.getString("value"));
        assertEquals("%tier% + 1", level.getString("tier-formula")); // everyone has level 1
        assertEquals(14, level.getInt("max-tier"));
        YamlConfiguration wheat = read("tracks/garden/garden_milestone_wheat.yml");
        assertEquals("%royalgarden_milestone_wheat_tier%", wheat.getString("value"));
        assertEquals(30, wheat.getInt("max-tier"));
        assertEquals(1, wheat.getInt("tier-xp"));
        YamlConfiguration cane = read("tracks/garden/garden_milestone_sugar_cane.yml");
        assertEquals("%royalgarden_milestone_sugar-cane_tier%", cane.getString("value"));
        assertEquals(3, cane.getInt("max-tier"));
        assertEquals(0, run(Set.of("RoyalGarden")).total());
        assertEquals("garden-milestones", Source.GARDEN_MILESTONES.id());
    }

    @Test
    void whatIsTurnedOffInTheGardenGetsNoTrack() throws Exception {
        file(GARDEN + "levels.yml", "enabled: false\n");
        file(GARDEN + "visitors.yml", "enabled: false\n");
        file(GARDEN + "milestones.yml", "enabled: false\ncrops:\n  wheat:\n    icon: wheat\n");
        assertEquals(0, run(Set.of("RoyalGarden")).total());
    }

    @Test
    void theShippedSkillTracksPayAsMuchAsAGeneratedOne() throws Exception {
        for (String skill : List.of("farming", "mining")) {
            YamlConfiguration track = new YamlConfiguration();
            track.loadFromString(Files.readString(Path.of("src/main/resources/tracks/skills/" + skill + ".yml")));
            assertEquals(Source.SKILLS.defaultTierXp, track.getString("tier-xp"));
        }
    }
}
