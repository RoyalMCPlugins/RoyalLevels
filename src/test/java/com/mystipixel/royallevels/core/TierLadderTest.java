package com.mystipixel.royallevels.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TierLadderTest {

    @Test
    void tiersAndXp() {
        TierLadder ladder = new TierLadder(List.of(10.0, 50.0, 250.0, 1000.0), List.of(5.0, 10.0, 15.0, 25.0));
        assertEquals(0, ladder.tierFor(0));
        assertEquals(0, ladder.tierFor(9.99));
        assertEquals(1, ladder.tierFor(10));
        assertEquals(2, ladder.tierFor(249));
        assertEquals(4, ladder.tierFor(1e9));
        assertEquals(30.0, ladder.xpAt(3), 1e-9);
        assertEquals(15.0, ladder.xpOf(3), 1e-9);
        assertEquals(55.0, ladder.totalXp(), 1e-9);
        assertEquals(0.0, ladder.xpOf(5), 1e-9);
        assertTrue(Double.isInfinite(ladder.requirement(5)));
        assertEquals(0, ladder.tierFor(Double.NaN));
    }

    @Test
    void missingAndBadTierXpPayNothing() {
        TierLadder ladder = new TierLadder(List.of(1.0, 2.0, 3.0), List.of(4.0, Double.NaN));
        assertEquals(4.0, ladder.totalXp(), 1e-9);
    }

    @Test
    void reachableCutsAtTheFirstBadRequirement() {
        List<String> warnings = new ArrayList<>();
        List<Double> cut = TierLadder.reachable(List.of(5.0, 10.0, 10.0, 20.0), warnings::add);
        assertEquals(List.of(5.0, 10.0), cut);
        assertEquals(1, warnings.size());
        assertEquals(List.of(), TierLadder.reachable(List.of(0.0, 1.0), w -> { }));
    }
}
