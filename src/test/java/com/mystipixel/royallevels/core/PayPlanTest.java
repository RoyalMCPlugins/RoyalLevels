package com.mystipixel.royallevels.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PayPlanTest {

    @Test
    void newLevelsArePaid() {
        PayPlan plan = PayPlan.of(12, 10, 10, true, true);
        assertEquals(11, plan.firstToPay());
        assertEquals(12, plan.lastToPay());
        assertEquals(12, plan.profilePaid());
        assertEquals(12, plan.playerPaid());
    }

    @Test
    void levelsPaidOnAnotherProfileAreNotPaidAgain() {
        // a new profile at level 30; the player was paid up to 50 on their main profile
        PayPlan plan = PayPlan.of(30, 29, 50, true, true);
        assertFalse(plan.paysAnything());
        assertEquals(30, plan.profilePaid());
        assertEquals(50, plan.playerPaid());
    }

    @Test
    void heldBackMarksNothingPaid() {
        PayPlan plan = PayPlan.of(12, 10, 10, true, false);
        assertFalse(plan.paysAnything());
        assertEquals(10, plan.profilePaid());
        assertEquals(10, plan.playerPaid());
    }

    @Test
    void heldBackLevelsArePaidLater() {
        // levels 11 and 12 were reached while the database was down: the profile record stayed at 10.
        // The record is read again as 10 and nothing new happened, so 11 and 12 pay now.
        PayPlan held = PayPlan.of(12, 10, 10, true, false);
        PayPlan plan = PayPlan.of(12, held.profilePaid(), held.playerPaid(), true, true);
        assertTrue(plan.pays(11));
        assertTrue(plan.pays(12));
        assertFalse(plan.pays(10));
        assertFalse(plan.pays(13));
    }

    @Test
    void heldBackLevelsAlreadyPaidElsewhereStayUnpaid() {
        // held back on this profile, but the per-player record shows another profile paid them meanwhile
        PayPlan plan = PayPlan.of(12, 10, 15, true, true);
        assertFalse(plan.paysAnything());
        assertEquals(12, plan.profilePaid());
    }

    @Test
    void perProfileUsesTheProfileRecord() {
        PayPlan plan = PayPlan.of(5, 3, 40, false, true);
        assertEquals(4, plan.firstToPay());
        assertEquals(5, plan.lastToPay());
        assertEquals(5, plan.profilePaid());
        assertEquals(40, plan.playerPaid());
    }

    @Test
    void loweredLevelPaysNothing() {
        // /royallevels set to a lower level
        PayPlan plan = PayPlan.of(5, 80, 80, true, true);
        assertFalse(plan.paysAnything());
        assertEquals(80, plan.profilePaid());
    }

    @Test
    void everyCountsLevelsNotLevelUps() {
        assertTrue(PayPlan.everyMatches(null, 3));
        assertTrue(PayPlan.everyMatches(1, 3));
        assertFalse(PayPlan.everyMatches(5, 3));
        assertTrue(PayPlan.everyMatches(5, 5));
        assertFalse(PayPlan.everyMatches(5, 8));
        assertTrue(PayPlan.everyMatches(5, 10));
        assertTrue(PayPlan.everyMatches(5, 15));
    }
}
