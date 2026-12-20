package com.mystipixel.royallevels.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RewardScheduleTest {

    @Test
    void everyLevel() {
        RewardSchedule s = new RewardSchedule("health", 1, null, null, null, null);
        assertFalse(s.matches(0));
        assertTrue(s.matches(1));
        assertEquals(25, s.cumulative(25));
    }

    @Test
    void startAndEvery() {
        RewardSchedule s = new RewardSchedule("armor", 1, 10, null, 5, null);
        assertFalse(s.matches(9));
        assertTrue(s.matches(10));
        assertFalse(s.matches(11));
        assertTrue(s.matches(15));
        assertEquals(3, s.cumulative(20));
    }

    @Test
    void endAndEveryCountFromStart() {
        RewardSchedule s = new RewardSchedule("x", 2, 1, 10, 2, null);
        assertTrue(s.matches(2));
        assertFalse(s.matches(3));
        assertFalse(s.matches(12));
        assertEquals(10, s.cumulative(100));
    }

    @Test
    void levelList() {
        RewardSchedule s = new RewardSchedule("x", 1, null, null, null, List.of(3, 7));
        assertEquals(1, s.cumulative(5));
        assertEquals(2, s.cumulative(8));
    }
}
