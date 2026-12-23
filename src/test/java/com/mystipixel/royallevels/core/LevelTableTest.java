package com.mystipixel.royallevels.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LevelTableTest {

    private static Curve curve(int max, java.util.function.IntToDoubleFunction cost) {
        return new Curve() {
            @Override
            public double xpToReach(int level) {
                return cost.applyAsDouble(level);
            }

            @Override
            public int maxLevel() {
                return max;
            }
        };
    }

    @Test
    void flatCurveMapsXpToLevels() {
        LevelTable table = new LevelTable(curve(Integer.MAX_VALUE, l -> 100));
        assertEquals(0, table.progress(0).level());
        assertEquals(0, table.progress(99.9).level());
        assertEquals(1, table.progress(100).level());
        assertEquals(12, table.progress(1250).level());
        assertEquals(50.0, table.progress(1250).current(), 1e-9);
        assertEquals(100.0, table.progress(1250).required(), 1e-9);
        assertEquals(1200.0, table.totalFor(12), 1e-9);
        assertEquals(100.0, table.costOf(7), 1e-9);
    }

    @Test
    void maxLevelStopsTheCurve() {
        LevelTable table = new LevelTable(curve(10, l -> l * 10.0));
        Progress top = table.progress(1e12);
        assertEquals(10, top.level());
        assertTrue(top.atMax());
        assertTrue(Double.isInfinite(table.totalFor(11)));
    }

    @Test
    void brokenCurveEndsInsteadOfLooping() {
        // a cost of 0 from level 5 on means levels 5+ can never be reached
        LevelTable table = new LevelTable(curve(Integer.MAX_VALUE, l -> l < 5 ? 10 : 0));
        assertEquals(4, table.progress(1e9).level());
        LevelTable throwing = new LevelTable(curve(Integer.MAX_VALUE, l -> {
            if (l > 3) throw new IllegalStateException();
            return 1;
        }));
        assertEquals(3, throwing.progress(100).level());
    }

    @Test
    void hardCapHoldsForHugeXp() {
        LevelTable table = new LevelTable(curve(Integer.MAX_VALUE, l -> 1));
        assertEquals(LevelTable.HARD_CAP, table.progress(1e15).level());
    }

    @Test
    void badXpIsZero() {
        LevelTable table = new LevelTable(curve(100, l -> 10));
        assertEquals(0, table.progress(Double.NaN).level());
        assertEquals(0, table.progress(-50).level());
        assertEquals(0, table.progress(Double.POSITIVE_INFINITY).level());
    }
}
