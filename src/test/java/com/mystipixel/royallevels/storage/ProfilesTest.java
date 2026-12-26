package com.mystipixel.royallevels.storage;

import com.mystipixel.royalcommon.profile.ProfileAnswer;
import com.mystipixel.royalcommon.profile.ProfileScope;
import com.mystipixel.royalcommon.profile.Skyblock;
import com.mystipixel.royalcommon.profile.testing.PretendSkyblock;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Adding RoyalSkyblock to a server with levels, and taking it away. Runs on SQLite, or on MySQL when
 * ROYALLEVELS_TEST_MYSQL holds host:port/database/user/password.
 */
class ProfilesTest {

    private static final Logger LOGGER = Logger.getLogger("test");
    private static final String NONE = Store.NO_PROFILE;

    @TempDir
    Path dir;

    private Database db;
    private Store store;
    private boolean perPlayer = true;

    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final String first = UUID.randomUUID().toString();
    private final String second = UUID.randomUUID().toString();

    @BeforeEach
    void open() throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        String mysql = System.getenv("ROYALLEVELS_TEST_MYSQL");
        if (mysql != null) {
            String[] parts = mysql.split("[:/]", -1);
            config.set("type", "mysql");
            config.set("table-prefix", "t" + ThreadLocalRandom.current().nextInt(1_000_000_000));
            config.set("mysql.host", parts[0]);
            config.set("mysql.port", Integer.parseInt(parts[1]));
            config.set("mysql.database", parts[2]);
            config.set("mysql.username", parts[3]);
            config.set("mysql.password", parts[4]);
        }
        db = Database.open(dir.toFile(), config, LOGGER);
        store = new Store(db, () -> perPlayer);
    }

    @AfterEach
    void close() {
        db.close();
    }

    private interface Work {
        void run(com.mystipixel.royalcommon.storage.Tx tx) throws Exception;
    }

    private void tx(Work work) throws Exception {
        db.tx().inTransaction(tx -> {
            try {
                work.run(tx);
            } catch (java.sql.SQLException | RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return null;
        });
    }

    private void save(UUID player, String profile, int level, double xp, String ledger) throws Exception {
        tx(tx -> store.saveProfile(tx, new ProfileRow(player, profile, "Name", false, level, xp, 0, ledger, -1)));
    }

    private StoredLevel find(UUID player) throws Exception {
        return db.tx().inTransaction(tx -> store.find(tx, player));
    }

    private double gain(UUID player) throws Exception {
        return store.seasonGains(store.seasonForBoard().id()).getOrDefault(player, 0.0);
    }

    private Store.Claim claim(UUID player, String profile, boolean takesUnowned) throws Exception {
        return db.tx().inTransaction(tx -> store.claimRewards(tx, player, profile, takesUnowned, position -> true));
    }

    @Test
    void theLineFollowsTheLevelToAProfileWithItsSeasonAndWhatWaits() throws Exception {
        save(alice, NONE, 5, 500, "a");
        tx(tx -> store.startSeason(tx, "one"));
        save(alice, NONE, 7, 700, "a");
        tx(tx -> store.addChange(tx, find(tx, alice), OfflineChange.Kind.GIVE, 50));

        perPlayer = false;
        assertEquals(700.0, store.bestTotals(false).get(alice)); // until they are back
        assertEquals(NONE, find(alice).profileKey());

        save(alice, first, 7, 700, "a");
        assertEquals(Map.of(alice, 700.0), store.bestTotals(false));
        assertEquals(200.0, gain(alice));
        assertEquals(first, find(alice).profileKey());
        assertEquals(1, find(alice).waiting().size());

        // the next write is about the same level and moves nothing
        save(alice, first, 8, 800, "a");
        assertEquals(300.0, gain(alice));
    }

    private StoredLevel find(com.mystipixel.royalcommon.storage.Tx tx, UUID player) throws Exception {
        return store.find(tx, player);
    }

    @Test
    void aProfileWithALevelOfItsOwnLeavesTheOldLineAlone() throws Exception {
        save(alice, NONE, 5, 500, "a");
        tx(tx -> store.startSeason(tx, "one"));
        perPlayer = false;
        save(alice, first, 0, 0, "new");
        assertEquals(0, find(alice).level());
        assertFalse(store.bestTotals(false).containsKey(alice)); // what the player really has now: nothing

        // staff move the level later, over what was earned meanwhile
        save(alice, first, 1, 100, "new");
        assertEquals(100.0, gain(alice));
        save(alice, first, 5, 500, "a");
        assertEquals(0.0, gain(alice));
        save(alice, first, 6, 600, "a");
        assertEquals(100.0, gain(alice));
        assertEquals(Map.of(alice, 600.0), store.bestTotals(false));
    }

    @Test
    void anotherProfileNeverTakesAProfilesLine() throws Exception {
        perPlayer = false;
        save(alice, first, 5, 500, "a");
        save(bob, NONE, 5, 500, "b");
        save(alice, second, 1, 100, "a");
        save(alice, second, 1, 100, "b");
        assertEquals(500.0, store.bestTotals(false).get(alice));
        assertEquals(500.0, store.bestTotals(false).get(bob));
    }

    @Test
    void aLevelFromAnOldVersionIsKnownByItsNumber() throws Exception {
        for (UUID player : new UUID[]{alice, bob}) {
            save(player, NONE, 5, 500, "x");
        }
        tx(tx -> {
            store.startSeason(tx, "one");
            try (var s = tx.connection().createStatement()) {
                s.executeUpdate("DELETE FROM " + db.t("off_season"));
            }
        });
        save(alice, NONE, 6, 600, "x");
        tx(tx -> {
            try (var s = tx.connection().createStatement()) {
                s.executeUpdate("DELETE FROM " + db.t("off_season"));
            }
        });
        perPlayer = false;
        tx(tx -> store.saveProfile(tx, new ProfileRow(alice, first, "Name", false, 7, 700, 0, "a", 6)));
        assertEquals(200.0, gain(alice));
        assertEquals(first, find(alice).profileKey());
        tx(tx -> store.saveProfile(tx, new ProfileRow(bob, second, "Name", false, 4, 400, 0, "b", 4)));
        assertEquals(0.0, gain(bob));
        assertEquals(500.0, db.tx().inTransaction(tx -> {
            try (var s = tx.connection().createStatement();
                 var rs = s.executeQuery("SELECT total_xp FROM " + db.t("profiles") + " WHERE player_uuid = '" + bob
                         + "' AND profile_key = 'default'")) {
                rs.next();
                return rs.getDouble(1);
            }
        }));
    }

    private void forgetLedgers() throws Exception {
        tx(tx -> {
            try (var s = tx.connection().createStatement()) {
                s.executeUpdate("DELETE FROM " + db.t("off_season"));
            }
        });
    }

    private void saveOld(String profile, int level, double xp, String ledger, int oldLevel) throws Exception {
        tx(tx -> store.saveProfile(tx, new ProfileRow(alice, profile, "Name", false, level, xp, 0, ledger, oldLevel)));
    }

    @Test
    void aLevelFromAnOldVersionTakesAProfileOverToo() throws Exception {
        save(alice, NONE, 5, 500, "x");
        forgetLedgers();
        perPlayer = false;
        saveOld(first, 0, 10, "new", -1);
        tx(tx -> store.startSeason(tx, "one"));
        saveOld(first, 5, 500, "a", 5);
        assertEquals(0.0, gain(alice));
        saveOld(first, 5, 540, "a", 5);
        assertEquals(40.0, gain(alice));
    }

    @Test
    void anOldLevelThatWasOnTheProfileAllAlongStaysWhatItIs() throws Exception {
        save(alice, NONE, 3, 300, "x");
        save(alice, first, 3, 330, "y");
        forgetLedgers();
        perPlayer = false;
        tx(tx -> store.startSeason(tx, "one"));
        saveOld(first, 3, 350, "a", 3);
        assertEquals(20.0, gain(alice));
        // a crash took the saved value back, so it has a new ledger
        saveOld(first, 3, 350, "b", 3);
        assertEquals(20.0, gain(alice));
    }

    @Test
    void anOldLevelOfZeroBringsItsWaitingChangesAlong() throws Exception {
        save(alice, NONE, 0, 40, "x");
        forgetLedgers();
        tx(tx -> store.addChange(tx, find(tx, alice), OfflineChange.Kind.GIVE, 50));
        perPlayer = false;
        saveOld(first, 0, 40, "a", 0);
        assertEquals(1, find(alice).waiting().size());
        assertEquals(first, find(alice).profileKey());
    }

    @Test
    void whatWaitedForTheReplacedLevelDoesNotHitTheNewOne() throws Exception {
        save(alice, NONE, 5, 500, "a");
        perPlayer = false;
        save(alice, first, 1, 100, "new");
        for (OfflineChange.Kind kind : List.of(OfflineChange.Kind.GIVE, OfflineChange.Kind.RESET, OfflineChange.Kind.GIVE)) {
            tx(tx -> store.addChange(tx, find(tx, alice), kind, 7));
        }
        save(alice, first, 5, 500, "a");
        assertEquals(List.of(OfflineChange.Kind.GIVE), find(alice).waiting().stream().map(OfflineChange::kind).toList());
    }

    @Test
    void whatWasCarriedOutOnTheReplacedLevelIsNotRepeatedOnTheNewOne() throws Exception {
        save(alice, NONE, 5, 500, "a");
        perPlayer = false;
        save(alice, first, 1, 100, "new");
        tx(tx -> store.addChange(tx, find(tx, alice), OfflineChange.Kind.RESET, 0));
        tx(tx -> store.settleChanges(tx, store.changes(tx, alice, first, true).stream().map(OfflineChange::id).toList(),
                List.of(), List.of()));
        save(alice, first, 5, 500, "a");
        assertTrue(db.tx().inTransaction(tx -> store.changes(tx, alice, first, false)).isEmpty());
    }

    @Test
    void aResetOnAProfileIsNotMistakenForAMovedLevel() throws Exception {
        save(alice, NONE, 5, 500, "x");
        save(alice, first, 5, 510, "y");
        forgetLedgers();
        perPlayer = false;
        tx(tx -> store.addChange(tx, new StoredLevel(alice, "Name", first, 5, 510, List.of()), OfflineChange.Kind.RESET, 0));
        saveOld(first, 5, 510, "a", 5);
        assertEquals(1, db.tx().inTransaction(tx -> store.changes(tx, alice, first, true)).size());
    }

    @Test
    void aCrashDoesNotChangeTheSeasonGain() throws Exception {
        perPlayer = false;
        save(alice, NONE, 5, 500, "x");
        save(alice, first, 5, 540, "y");
        forgetLedgers();
        tx(tx -> store.startSeason(tx, "one"));
        saveOld(first, 6, 600, "a", 5);
        saveOld(first, 6, 600, "b", 5);
        assertEquals(60.0, gain(alice));

        // first seen during the season with 300 XP from before, then again because the saved level was lost
        for (String ledger : List.of("c", "d")) {
            tx(tx -> store.saveProfile(tx, new ProfileRow(bob, second, "Name", false, 3, 300, 300, ledger, -1)));
        }
        tx(tx -> store.saveProfile(tx, new ProfileRow(bob, second, "Name", false, 4, 400, 300, "d", -1)));
        assertEquals(100.0, gain(bob));
    }

    @Test
    void aResetMadeBeforeFindsTheLevelAfterwards() throws Exception {
        save(alice, NONE, 5, 500, "a");
        tx(tx -> store.addChange(tx, find(tx, alice), OfflineChange.Kind.RESET, 0));
        assertTrue(store.bestTotals(false).isEmpty());
        perPlayer = false;
        save(alice, first, 5, 500, "a");
        List<OfflineChange> waiting = db.tx().inTransaction(tx -> store.changes(tx, alice, first, true));
        assertEquals(List.of(OfflineChange.Kind.RESET), waiting.stream().map(OfflineChange::kind).toList());

        // and without RoyalSkyblock it is where it was
        perPlayer = true;
        save(bob, NONE, 5, 500, "b");
        tx(tx -> store.addChange(tx, find(tx, bob), OfflineChange.Kind.RESET, 0));
        save(bob, NONE, 5, 500, "b");
        assertEquals(1, db.tx().inTransaction(tx -> store.changes(tx, bob, NONE, true)).size());
    }

    @Test
    void withoutProfilesOnlyLinesWithoutOneCount() throws Exception {
        save(alice, first, 9, 900, "a");
        save(alice, NONE, 1, 100, "b");
        save(bob, second, 9, 900, "c");
        assertEquals(Map.of(alice, 100.0), store.bestTotals(false));
        assertEquals(1, find(alice).level());
        assertNull(find(bob));
        perPlayer = false;
        assertEquals(Map.of(alice, 900.0, bob, 900.0), store.bestTotals(false));
        assertEquals(9, find(alice).level());
    }

    private void placeFirst(String profile) throws Exception {
        save(alice, profile, 0, 0, "a");
        tx(tx -> store.startSeason(tx, "one"));
        save(alice, profile, 1, 100, "a");
        tx(tx -> store.endSeason(tx, position -> true));
    }

    @Test
    void aRewardWithoutAProfileWaitsForOneThatMayHaveIt() throws Exception {
        placeFirst(NONE);
        perPlayer = false;
        assertTrue(claim(alice, first, false).now().isEmpty());
        assertEquals(1, claim(alice, first, false).elsewhere().size());
        assertEquals(1, claim(alice, second, true).now().size());
        assertTrue(claim(alice, first, true).now().isEmpty());
    }

    @Test
    void theRewardOfALostProfileWaitsTheSameWay() throws Exception {
        perPlayer = false;
        placeFirst(first);
        assertTrue(claim(alice, second, true).now().isEmpty());
        tx(tx -> store.freeRewards(tx, alice, first));
        assertTrue(claim(alice, second, false).now().isEmpty());
        assertEquals(1, claim(alice, second, true).now().size());
    }

    @Test
    void aRewardMovesWithTheLevelUnlessTheProfileMayNotHaveIt() throws Exception {
        placeFirst(NONE);
        perPlayer = false;
        tx(tx -> store.saveProfile(tx, new ProfileRow(alice, first, "Name", true, 1, 100, 0, "a", -1)));
        assertTrue(claim(alice, first, false).now().isEmpty());
        assertEquals(1, claim(alice, second, true).now().size());
    }

    @Test
    void handingBackFreesWhatWaitedOnProfiles() throws Exception {
        perPlayer = false;
        placeFirst(first);
        perPlayer = true;
        assertTrue(claim(alice, NONE, true).now().isEmpty());
        Store.HandedBack back = db.tx().inTransaction(tx -> store.handBack(tx, alice));
        assertEquals(1, back.rewards());
        assertEquals(1, back.best().level());
        assertEquals(1, claim(alice, NONE, true).now().size());
        assertEquals(0, db.tx().inTransaction(tx -> store.handBack(tx, alice)).rewards());
        assertNull(db.tx().inTransaction(tx -> store.handBack(tx, bob)).best());
    }

    // --- whether levels are open at all ---

    private ProfileScope start(PretendSkyblock skyblock, File folder) throws Exception {
        ProfileScope scope = ProfileScope.builder(folder, LOGGER).skyblock(skyblock).perPlayerWord(NONE)
                .hasProfileData(() -> {
                    try {
                        return store.anyProfileRows();
                    } catch (java.sql.SQLException e) {
                        return true;
                    }
                }).build();
        scope.start();
        return scope;
    }

    @Test
    void levelsStayClosedWhenRoyalSkyblockIsMissingAtAStart() throws Exception {
        File folder = new File(dir.toFile(), "plugins/RoyalLevels");
        assertTrue(folder.mkdirs());
        assertEquals(NONE, start(new PretendSkyblock(Skyblock.State.ABSENT), folder).now(alice).key().scope());

        // the first start with this version: a line of a profile and the folder say what was here
        save(alice, first, 1, 100, "a");
        assertTrue(new File(dir.toFile(), "plugins/RoyalSkyblock").mkdirs());
        assertEquals(ProfileAnswer.Mode.NOT_NOW,
                start(new PretendSkyblock(Skyblock.State.ABSENT), folder).now(alice).mode());

        PretendSkyblock running = new PretendSkyblock();
        ProfileScope scope = start(running, folder);
        UUID profile = running.create(alice, "solo");
        running.join(alice, profile);
        assertEquals(profile.toString(), scope.now(alice).key().scope());

        ProfileScope gone = start(new PretendSkyblock(Skyblock.State.ABSENT), folder);
        assertFalse(gone.now(alice).reason().passing());
        assertFalse(gone.isPerPlayer());
        assertTrue(gone.confirmRemoval("staff"));
        assertTrue(start(new PretendSkyblock(Skyblock.State.ABSENT), folder).isPerPlayer());
    }
}
