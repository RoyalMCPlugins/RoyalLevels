package com.mystipixel.royallevels.core;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class NextStepTest {

    private static final TierLadder KILLS = new TierLadder(List.of(10.0, 50.0), List.of(5.0, 10.0));
    private static final TierLadder LEVELS = new TierLadder(List.of(1.0, 2.0, 3.0, 4.0), List.of(5.0));

    @Test
    void measuresTheWayFromTheLastTier() {
        NextStep step = NextStep.of("zombie", KILLS, 30, 0);
        assertEquals(2, step.tier());
        assertEquals(0.5, step.done());
        assertNull(NextStep.of("zombie", KILLS, 50, 0));
        assertEquals(1, NextStep.of("zombie", KILLS, 0, 0).tier());
    }

    @Test
    void aWholeLevelTakesItsProgressFromThePluginBehindIt() {
        assertEquals(0.0, NextStep.of("mining", LEVELS, 2, 0).done());
        assertEquals(0.75, NextStep.of("mining", LEVELS, 2, 0.75).done());
        // a tier every ten levels: 12 levels and a half is a quarter of the way from 10 to 20
        assertEquals(0.25, NextStep.of("island", new TierLadder(List.of(10.0, 20.0), List.of()), 12, 0.5).done());
    }

    @Test
    void theClosestComeFirstThenTheLeastFarAlong() {
        List<String> order = Stream.of(new NextStep("late", 0, 9, 10), new NextStep("half", 0.5, 9, 10),
                        new NextStep("early", 0, 1, 10), new NextStep("almost", 0.9, 2, 3))
                .sorted(NextStep.CLOSEST).map(NextStep::track).toList();
        assertEquals(List.of("almost", "half", "early", "late"), order);
    }

    @Test
    void knowsThePlaceholdersOfTheEcoPlugins() {
        assertEquals("%ecoskills_mining_percentage_progress%", NextStep.progressPlaceholder("%ecoskills_mining%"));
        assertEquals("%ecojobs_miner_percentage_progress%", NextStep.progressPlaceholder("%ecojobs_miner_level%"));
        assertEquals("%ecocollections_sugar_cane_percent%", NextStep.progressPlaceholder("%ecocollections_sugar_cane%"));
        assertNull(NextStep.progressPlaceholder("%ecoskills_mining% + %ecoskills_farming%"));
        assertNull(NextStep.progressPlaceholder("%royalskyblock_level%"));
    }
}
