package com.mystipixel.royallevels.storage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StoreTest {

    @TempDir
    Path dir;

    private Database db;
    private Store store;

    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    @BeforeEach
    void open() throws Exception {
        File folder = dir.toFile();
        db = Database.open(folder, null, Logger.getLogger("test"));
        store = new Store(db);
    }

    @AfterEach
    void close() {
        db.close();
    }

    private void save(UUID player, String profile, boolean ironman, double xp) throws Exception {
        db.tx().inTransaction(tx -> {
            store.saveProfile(tx, new ProfileRow(player, profile, "p", ironman, 0, xp));
            return null;
        });
    }

    @Test
    void reopeningKeepsTheSchema() throws Exception {
        save(alice, "a1", false, 10);
        db.close();
        db = Database.open(dir.toFile(), null, Logger.getLogger("test"));
        store = new Store(db);
        assertEquals(10.0, store.bestTotals(false).get(alice));
    }

    @Test
    void boardUsesEachPlayersBestProfile() throws Exception {
        save(alice, "a1", false, 100);
        save(alice, "a2", true, 300);
        save(alice, "a1", false, 150); // upsert
        save(bob, "b1", false, 200);
        Map<UUID, Double> all = store.bestTotals(false);
        assertEquals(300.0, all.get(alice));
        assertEquals(200.0, all.get(bob));
        Map<UUID, Double> ironman = store.bestTotals(true);
        assertEquals(300.0, ironman.get(alice));
        assertFalse(ironman.containsKey(bob));
    }

    @Test
    void deletingAProfileRemovesItsLine() throws Exception {
        save(alice, "a1", false, 100);
        save(alice, "a2", false, 50);
        db.tx().inTransaction(tx -> store.deleteProfile(tx, "a1"));
        assertEquals(50.0, store.bestTotals(false).get(alice));
        db.tx().inTransaction(tx -> {
            store.deleteProfile(tx, alice, "a2");
            return null;
        });
        assertTrue(store.bestTotals(false).isEmpty());
    }

    @Test
    void paidLevelOnlyRises() throws Exception {
        db.tx().inTransaction(tx -> {
            assertEquals(0, store.paidLevel(tx, alice));
            store.raisePaidLevel(tx, alice, 5);
            store.raisePaidLevel(tx, alice, 3);
            assertEquals(5, store.paidLevel(tx, alice));
            return null;
        });
    }

    @Test
    void seasonsCountOnlyXpGainedDuringTheSeason() throws Exception {
        save(alice, "a1", false, 1000);
        assertNull(store.seasonForBoard());

        Season season = db.tx().inTransaction(tx -> store.startSeason(tx, "Winter"));
        assertTrue(season.active());
        assertTrue(db.tx().inTransaction(tx -> store.activeSeason(tx)).active());
        assertTrue(store.seasonGains(season.id()).isEmpty()); // no gain yet

        save(alice, "a1", false, 1250);
        // bob's first save during the season is his baseline, so his backfill never counts
        save(bob, "b1", false, 5000);
        save(bob, "b1", false, 5100);
        Map<UUID, Double> gains = store.seasonGains(season.id());
        assertEquals(250.0, gains.get(alice));
        assertEquals(100.0, gains.get(bob));

        Season ended = db.tx().inTransaction(tx -> store.endSeason(tx));
        assertNotNull(ended);
        assertFalse(ended.active());
        save(alice, "a1", false, 9999); // after the end: the final board does not move
        assertEquals(250.0, store.seasonGains(ended.id()).get(alice));
        assertEquals(ended.id(), store.seasonForBoard().id());

        assertNull(db.tx().inTransaction(tx -> store.endSeason(tx)));
        Season next = db.tx().inTransaction(tx -> store.startSeason(tx, "Spring"));
        assertTrue(next.id() > season.id());
        assertTrue(store.seasonGains(next.id()).isEmpty());
    }

    @Test
    void aFormerCoopMemberLeavesTheBoardsAndKeepsTheirSeasonStart() throws Exception {
        save(alice, "coop", false, 100);
        save(bob, "coop", false, 50);
        Season season = db.tx().inTransaction(tx -> store.startSeason(tx, "one"));
        save(alice, "coop", false, 160);
        db.tx().inTransaction(tx -> {
            store.hideProfile(tx, alice, "coop");
            return null;
        });
        assertEquals(Map.of(bob, 50.0), store.bestTotals(false));
        assertTrue(store.seasonGains(season.id()).isEmpty());
        // back in the coop: the next load writes the row, and the gain counts from the season start
        save(alice, "coop", false, 160);
        assertEquals(60.0, store.seasonGains(season.id()).get(alice));
    }

    private void save(UUID player, double xp, double offSeason) throws Exception {
        db.tx().inTransaction(tx -> {
            store.saveProfile(tx, new ProfileRow(player, "main", "p", false, 0, xp, offSeason));
            return null;
        });
    }

    @Test
    void xpFromConfigOrAdminsDoesNotCountAsSeasonProgress() throws Exception {
        save(alice, 100, 0);
        Season season = db.tx().inTransaction(tx -> store.startSeason(tx, "one"));
        // a new track backfills 500, and 40 is earned by playing
        save(alice, 640, 500);
        assertEquals(40.0, store.seasonGains(season.id()).get(alice));
        // that track is removed again: the gain stays
        save(alice, 140, -500);
        assertEquals(40.0, store.seasonGains(season.id()).get(alice));
    }

    @Test
    void aProfileFirstSeenDuringASeasonStartsAtItsXpWithoutAShift() throws Exception {
        Season season = db.tx().inTransaction(tx -> store.startSeason(tx, "one"));
        save(alice, 500, 500);
        assertTrue(store.seasonGains(season.id()).isEmpty());
        save(alice, 530, 0);
        assertEquals(30.0, store.seasonGains(season.id()).get(alice));
    }
}
