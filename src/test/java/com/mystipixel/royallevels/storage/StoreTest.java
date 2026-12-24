package com.mystipixel.royallevels.storage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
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

    private Season start(String name) throws Exception {
        return db.tx().inTransaction(tx -> store.startSeason(tx, name, position -> position <= 2));
    }

    private Season end() throws Exception {
        return db.tx().inTransaction(tx -> store.endSeason(tx, position -> position <= 2));
    }

    private Store.Claim claim(UUID player, String profile) throws Exception {
        return db.tx().inTransaction(tx -> store.claimRewards(tx, player, profile, "default", position -> true));
    }

    @Test
    void aSeasonRewardIsGivenOnceAndOnTheProfileThatEarnedIt() throws Exception {
        UUID carol = UUID.randomUUID();
        for (UUID player : new UUID[]{alice, bob, carol}) {
            save(player, "main-" + player, false, 0);
        }
        save(alice, "iron", true, 0);
        start("one");
        save(alice, "main-" + alice, false, 10);
        save(alice, "iron", true, 300);
        save(bob, "main-" + bob, false, 200);
        save(carol, "main-" + carol, false, 100);
        Season ended = end();

        assertEquals(List.of(alice, bob, carol), db.tx().inTransaction(tx -> store.results(tx, ended, 0, 10))
                .stream().map(SeasonResult::player).toList());
        assertEquals(1, db.tx().inTransaction(tx -> store.results(tx, ended, 2, 10)).size());

        Store.Claim wrongProfile = claim(alice, "main-" + alice);
        assertTrue(wrongProfile.now().isEmpty());
        assertEquals(1, wrongProfile.elsewhere().size());
        Store.Claim right = claim(alice, "iron");
        assertEquals(1, right.now().getFirst().position());
        assertEquals("one", right.now().getFirst().season());
        assertTrue(claim(alice, "iron").now().isEmpty());
        assertTrue(claim(carol, "main-" + carol).now().isEmpty()); // third: no reward

        // one that could not be handed out goes back
        db.tx().inTransaction(tx -> {
            store.releaseReward(tx, alice, ended.id());
            return null;
        });
        assertEquals(1, claim(alice, "iron").now().size());
    }

    @Test
    void aRewardWaitsWhileItCannotBeGiven() throws Exception {
        save(alice, "a", false, 0);
        start("one");
        save(alice, "a", false, 10);
        end();
        assertTrue(db.tx().inTransaction(tx -> store.claimRewards(tx, alice, "a", "default", p -> false)).now().isEmpty());
        assertEquals(1, claim(alice, "a").now().size());
    }

    @Test
    void finalStandingsOutliveTheProfileAndItsRewardCanBeGivenElsewhere() throws Exception {
        save(alice, "a", false, 0);
        save(bob, "coop", false, 0);
        start("one");
        save(alice, "a", false, 10);
        save(bob, "coop", false, 5);
        Season ended = end();
        db.tx().inTransaction(tx -> store.deleteProfile(tx, "a"));
        db.tx().inTransaction(tx -> {
            store.hideProfile(tx, bob, "coop");
            return null;
        });
        assertEquals(Map.of(alice, 10.0, bob, 5.0), store.seasonStandings(ended));
        assertEquals(1, claim(alice, "other").now().size());
        assertEquals(1, claim(bob, "other").now().size());
    }

    @Test
    void anAdminResetTakesThePlayerOutOfEndedSeasons() throws Exception {
        save(alice, "a", false, 0);
        start("one");
        save(alice, "a", false, 10);
        Season ended = end();
        db.tx().inTransaction(tx -> {
            store.deleteProfile(tx, alice, "a");
            store.deleteResults(tx, alice, "a");
            return null;
        });
        assertTrue(store.seasonStandings(ended).isEmpty());
    }

    @Test
    void startingASeasonEndsTheRunningOneWithItsRewards() throws Exception {
        save(alice, "a", false, 0);
        start("one");
        save(alice, "a", false, 10);
        start("two");
        assertEquals(1, claim(alice, "a").now().size());
        assertEquals(List.of("two", "one"),
                db.tx().inTransaction(tx -> store.seasons(tx)).stream().map(Season::name).toList());
    }
}
