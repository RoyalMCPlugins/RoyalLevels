package com.mystipixel.royallevels.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LevelDataTest {

    @Test
    void roundTrips() {
        LevelData data = LevelData.fresh();
        data.raise("mining", 12);
        data.raise("wheat_collection", 3.5);
        data.bonus(-40.25);
        data.level(7);
        data.paid(6);
        data.seeded(true);
        LevelData back = LevelData.decode(data.encode());
        assertNotNull(back);
        assertEquals(12.0, back.value("mining"));
        assertEquals(3.5, back.value("wheat_collection"));
        assertEquals(-40.25, back.bonus());
        assertEquals(7, back.level());
        assertEquals(6, back.paid());
        assertTrue(back.seeded());
        assertEquals(data.encode(), back.encode());
    }

    @Test
    void raiseOnlyGoesUp() {
        LevelData data = LevelData.fresh();
        assertTrue(data.raise("a", 10));
        assertFalse(data.raise("a", 5));
        assertFalse(data.raise("a", Double.NaN));
        assertEquals(10.0, data.value("a"));
        data.set("a", 2);
        assertEquals(2.0, data.value("a"));
        data.set("a", 0);
        assertFalse(data.values().containsKey("a"));
    }

    @Test
    void blankIsFreshAndJunkIsNull() {
        LevelData fresh = LevelData.decode("");
        assertNotNull(fresh);
        assertFalse(fresh.seeded());
        assertNotNull(LevelData.decode(null));
        assertNull(LevelData.decode("2;b=0"));
        assertNull(LevelData.decode("1;b=abc"));
        assertNull(LevelData.decode("1;t=Bad-Id:4"));
        assertNull(LevelData.decode("1;t=noColon"));
        assertNull(LevelData.decode("garbage"));
    }

    @Test
    void unknownKeysAreIgnoredAndNanIsCleared() {
        LevelData data = LevelData.decode("1;b=NaN;l=-3;x=future;t=a:1.0");
        assertNotNull(data);
        assertEquals(0.0, data.bonus());
        assertEquals(0, data.level());
        assertEquals(1.0, data.value("a"));
    }

    @Test
    void seenTracksRoundTrip() {
        LevelData data = LevelData.fresh();
        assertFalse(data.seen("mining"));
        data.markSeen("mining");
        data.markSeen("Bad Id");
        LevelData back = LevelData.decode(data.encode());
        assertNotNull(back);
        assertTrue(back.seen("mining"));
        assertFalse(back.seen("Bad Id"));
        assertNull(LevelData.decode("1;k=Bad-Id"));
    }

    @Test
    void badBonusKeepsTheOldValue() {
        LevelData data = LevelData.fresh();
        data.bonus(50);
        data.bonus(Double.POSITIVE_INFINITY);
        assertEquals(50.0, data.bonus());
    }

    @Test
    void totalRoundTripsAndIsAbsentInOlderValues() {
        assertNull(LevelData.decode("1;b=0.0;l=3;p=3;s=1;k=;t=mining:5.0").total());
        LevelData data = LevelData.fresh();
        data.total(1250.5);
        assertEquals(1250.5, LevelData.decode(data.encode()).total());
    }

    @Test
    void aDamagedValueStillGivesItsPaidRecord() {
        String damaged = "1;b=0.0;l=12;p=11;s=1;k=;t=mining:oops";
        assertNull(LevelData.decode(damaged));
        assertEquals(11, LevelData.salvagePaid(damaged));
        assertEquals(0, LevelData.salvagePaid("garbage"));
        assertEquals(0, LevelData.salvagePaid(null));
    }

    @Test
    void offSeasonXpAndChangesRoundTrip() {
        LevelData data = LevelData.fresh();
        data.addOffSeason(12.5);
        data.addOffSeason(-20);
        data.addChange(7);
        data.addChange(12);
        LevelData back = LevelData.decode(data.encode());
        assertEquals(-7.5, back.offSeason());
        assertEquals(data.ledger(), back.ledger());
        assertEquals(java.util.Set.of(7L, 12L), back.changes());
        back.changes(java.util.List.of());
        assertTrue(LevelData.decode(back.encode()).changes().isEmpty());
        assertNull(LevelData.decode("1;f=12"));
        assertEquals(java.util.Set.of(7L, 12L), LevelData.salvageChanges(data.encode().replace("l=", "l=x")));
        assertTrue(LevelData.salvageChanges("1;l=x").isEmpty());
    }

    @Test
    void aValueWithoutOffSeasonXpStartsANewLedger() {
        String old = "1;b=0.0;l=3;p=3;s=1;n=5.0;k=;t=mining:5.0";
        assertEquals(0.0, LevelData.decode(old).offSeason());
        assertFalse(LevelData.decode(old).ledger().equals(LevelData.decode(old).ledger()));
    }

    @Test
    void anOldLevelIsRememberedUntilTheDatabaseKnowsIt() {
        assertEquals(-1, LevelData.decode("").oldLevel());
        assertEquals(-1, LevelData.decode(LevelData.fresh().encode()).oldLevel());
        LevelData old = LevelData.decode("1;b=5.0;l=3;p=3;s=1;k=;t=");
        assertEquals(3, old.oldLevel());
        old.level(4);
        LevelData again = LevelData.decode(old.encode());
        assertEquals(3, again.oldLevel());
        assertEquals(old.ledger(), again.ledger());
        again.oldLevelNoted();
        assertEquals(-1, LevelData.decode(again.encode()).oldLevel());
    }
}
