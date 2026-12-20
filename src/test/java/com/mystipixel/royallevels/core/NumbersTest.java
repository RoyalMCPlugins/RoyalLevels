package com.mystipixel.royallevels.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NumbersTest {

    @Test
    void readsOnlyPlainNumbers() {
        assertEquals(12.0, Numbers.parse("12").getAsDouble());
        assertEquals(12.5, Numbers.parse(" 12.5 ").getAsDouble());
        assertEquals(1250.0, Numbers.parse("1,250").getAsDouble());
        assertEquals(-3.0, Numbers.parse("-3").getAsDouble());
        for (String bad : new String[]{"", "MAX", "1.2k", "%ecoskills_mining%", "1,25", "12abc", "NaN", "Infinity", "1e5"}) {
            assertFalse(Numbers.parse(bad).isPresent(), bad);
        }
        assertFalse(Numbers.parse(null).isPresent());
    }

    @Test
    void arithmetic() {
        assertTrue(Numbers.isArithmetic("10 + 5 * 2"));
        assertTrue(Numbers.isArithmetic("(3)^2"));
        assertFalse(Numbers.isArithmetic("+-"));
        assertFalse(Numbers.isArithmetic("%x% + 1"));
        assertFalse(Numbers.isArithmetic(""));
    }
}
