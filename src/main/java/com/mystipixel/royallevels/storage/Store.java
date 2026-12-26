package com.mystipixel.royallevels.storage;

import com.mystipixel.royalcommon.storage.Dialect;
import com.mystipixel.royalcommon.storage.Tx;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;

/**
 * Every query the plugin runs. Write methods take an open {@link Tx} and do nothing outside it, so a
 * retried transaction is safe. The leaderboard reads use their own connection, since eco calls them
 * off the main thread on its own schedule.
 */
public final class Store {

    /** The profile key of everything that belongs to a player and not to one of their profiles. */
    public static final String NO_PROFILE = "default";

    /** Longer than any sensible save-interval of eco. */
    static final long KEEP_CARRIED_OUT_MILLIS = 15 * 60 * 1000L;

    private final Database db;
    private final BooleanSupplier perPlayer;

    public Store(Database db) {
        this(db, () -> false);
    }

    /** @param perPlayer whether this server has no profiles, so that lines of profiles are not anyone's level here */
    public Store(Database db, BooleanSupplier perPlayer) {
        this.db = db;
        this.perPlayer = perPlayer;
    }

    public Database database() {
        return db;
    }

    private String t(String name) {
        return db.t(name);
    }

    public long now(Tx tx) throws SQLException {
        try (Statement s = tx.connection().createStatement();
             ResultSet rs = s.executeQuery("SELECT " + tx.dialect().nowMillis())) {
            rs.next();
            return rs.getLong(1);
        }
    }

    // ---- profiles ----

    /**
     * Writes a profile's line. During a season, a profile seen for the first time gets its season
     * starting point at the XP it has now, so XP earned before the season (or a first-join backfill)
     * never counts toward the season board. After that, {@link ProfileRow#offSeasonXp} moves the starting
     * point, so XP earned between seasons, from a new track, a changed tier-xp or an admin does not count as season
     * progress.
     */
    public void saveProfile(Tx tx, ProfileRow row) throws SQLException {
        Connection c = tx.connection();
        long now = now(tx);
        followLevel(tx, row);
        try (PreparedStatement ps = c.prepareStatement(tx.dialect() == Dialect.MYSQL
                ? "INSERT INTO " + t("profiles") + " (player_uuid, profile_key, player_name, ironman, level, total_xp, "
                + "updated_at) VALUES (?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE player_name = VALUES(player_name), "
                + "ironman = VALUES(ironman), level = VALUES(level), total_xp = VALUES(total_xp), "
                + "updated_at = VALUES(updated_at)"
                : "INSERT INTO " + t("profiles") + " (player_uuid, profile_key, player_name, ironman, level, total_xp, "
                + "updated_at) VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (player_uuid, profile_key) DO UPDATE SET "
                + "player_name = excluded.player_name, ironman = excluded.ironman, level = excluded.level, "
                + "total_xp = excluded.total_xp, updated_at = excluded.updated_at")) {
            ps.setString(1, row.player().toString());
            ps.setString(2, row.profileKey());
            ps.setString(3, row.name());
            ps.setInt(4, row.ironman() ? 1 : 0);
            ps.setInt(5, row.level());
            ps.setDouble(6, row.totalXp());
            ps.setLong(7, now);
            ps.executeUpdate();
        }
        double shift = takeOffSeason(tx, row);
        Season season = activeSeason(tx);
        if (season != null) {
            try (PreparedStatement ps = c.prepareStatement(tx.dialect().insertIgnore() + " INTO " + t("season_base")
                    + " (season_id, player_uuid, profile_key, base_xp) VALUES (?, ?, ?, ?)")) {
                ps.setLong(1, season.id());
                ps.setString(2, row.player().toString());
                ps.setString(3, row.profileKey());
                ps.setDouble(4, row.totalXp());
                if (ps.executeUpdate() > 0) {
                    return; // the starting point is the XP they have now, all of it included
                }
            }
            if (shift != 0) {
                try (PreparedStatement ps = c.prepareStatement("UPDATE " + t("season_base")
                        + " SET base_xp = base_xp + ? WHERE season_id = ? AND player_uuid = ? AND profile_key = ?")) {
                    ps.setDouble(1, shift);
                    ps.setLong(2, season.id());
                    ps.setString(3, row.player().toString());
                    ps.setString(4, row.profileKey());
                    ps.executeUpdate();
                }
            }
        }
    }

    /**
     * When RoyalSkyblock is added to a server, it moves a player's saved level to one of their profiles, at once or
     * when staff ask it to. The ledger in the level tells that this is the one the line without a profile was about, so
     * that line, its season progress and what waits for it go along. The same the other way round.
     */
    private void followLevel(Tx tx, ProfileRow row) throws SQLException {
        String known = ledger(tx, row.player(), row.profileKey());
        if (row.ledger().isEmpty() || row.ledger().equals(known)) {
            return;
        }
        String from = null;
        try (PreparedStatement ps = tx.connection().prepareStatement("SELECT profile_key FROM " + t("off_season")
                + " WHERE player_uuid = ? AND ledger = ? AND profile_key <> ?")) {
            ps.setString(1, row.player().toString());
            ps.setString(2, row.ledger());
            ps.setString(3, row.profileKey());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (NO_PROFILE.equals(rs.getString(1)) != NO_PROFILE.equals(row.profileKey())) {
                        from = rs.getString(1);
                    }
                }
            }
        }
        if (from == null && isOldLevel(tx, row, known)) {
            from = NO_PROFILE;
        }
        if (from != null) {
            moveLine(tx, row.player(), from, row.profileKey(), row.ironman());
        }
    }

    private String ledger(Tx tx, UUID player, String profileKey) throws SQLException {
        try (PreparedStatement ps = tx.connection().prepareStatement("SELECT ledger FROM " + t("off_season")
                + " WHERE player_uuid = ? AND profile_key = ?")) {
            ps.setString(1, player.toString());
            ps.setString(2, profileKey);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    // A level saved before there were ledgers. When the profile has a line, that one is about another level only if it has
    // a ledger and is lower: after a crash the saved level can be older than its own line, but not higher.
    private boolean isOldLevel(Tx tx, ProfileRow row, String known) throws SQLException {
        if (row.oldLevel() < 0 || NO_PROFILE.equals(row.profileKey())
                || ledger(tx, row.player(), NO_PROFILE) != null) {
            return false;
        }
        if (hasReset(tx, row.player(), row.profileKey())) {
            return false; // that took the profile's own line away
        }
        boolean same = hasReset(tx, row.player(), NO_PROFILE);
        try (PreparedStatement ps = tx.connection().prepareStatement("SELECT profile_key, level FROM " + t("profiles")
                + " WHERE player_uuid = ?")) {
            ps.setString(1, row.player().toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (rs.getString(1).equals(row.profileKey()) && (known == null || rs.getInt(2) >= row.oldLevel())) {
                        return false;
                    }
                    same |= NO_PROFILE.equals(rs.getString(1)) && rs.getInt(2) == row.oldLevel();
                }
            }
        }
        return same;
    }

    private boolean hasReset(Tx tx, UUID player, String profileKey) throws SQLException {
        return changes(tx, player, profileKey, false).stream()
                .anyMatch(change -> change.kind() == OfflineChange.Kind.RESET);
    }

    private void moveLine(Tx tx, UUID player, String from, String to, boolean ironman) throws SQLException {
        // the level that was on the target is gone, and its season progress with it; places in ended seasons stay
        delete(tx, "season_base", player, to);
        delete(tx, "off_season", player, to);
        // a reset or a set level that waits there was about that level too, and so was all that came before it
        try (PreparedStatement ps = tx.connection().prepareStatement("DELETE FROM " + t("changes")
                + " WHERE player_uuid = ? AND profile_key = ? AND applied > 0")) {
            ps.setString(1, player.toString());
            ps.setString(2, to);
            ps.executeUpdate();
        }
        List<OfflineChange> waiting = changes(tx, player, to, true);
        while (waiting.stream().anyMatch(change -> change.kind() != OfflineChange.Kind.GIVE)) {
            try (PreparedStatement ps = tx.connection().prepareStatement("DELETE FROM " + t("changes") + " WHERE token = ?")) {
                ps.setLong(1, waiting.removeFirst().id());
                ps.executeUpdate();
            }
        }
        delete(tx, "profiles", player, from); // the caller writes the new one
        List<String> tables = new ArrayList<>(List.of("season_base", "off_season", "changes"));
        if (!ironman) {
            // otherwise a reward goes on waiting for a profile that may have it
            tables.add("season_results");
        }
        for (String table : tables) {
            try (PreparedStatement ps = tx.connection().prepareStatement("UPDATE " + t(table)
                    + " SET profile_key = ? WHERE player_uuid = ? AND profile_key = ?")) {
                ps.setString(1, to);
                ps.setString(2, player.toString());
                ps.setString(3, from);
                ps.executeUpdate();
            }
        }
    }

    /** Whether anything here belongs to a profile. */
    public boolean anyProfileRows() throws SQLException {
        return db.tx().inTransaction(tx -> {
            try (PreparedStatement ps = tx.connection().prepareStatement("SELECT 1 FROM " + t("profiles")
                    + " WHERE profile_key <> ? LIMIT 1")) {
                ps.setString(1, NO_PROFILE);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next();
                }
            }
        });
    }

    /**
     * Takes in a profile's off-season XP and returns what is new since the last write. Because the profile keeps the
     * whole count and this keeps how much of it was taken in, a write that was lost to a crash is made up for by
     * the next one, also when a season has started in between. A new ledger means that a crash took the saved level back
     * to before its first count, so everything known here is counted again in the new one. Unless an older version saved the level meanwhile: that
     * lost the count and kept the XP.
     */
    private double takeOffSeason(Tx tx, ProfileRow row) throws SQLException {
        double known = 0;
        boolean stored = false;
        try (PreparedStatement ps = tx.connection().prepareStatement("SELECT ledger, xp FROM " + t("off_season")
                + " WHERE player_uuid = ? AND profile_key = ?")) {
            ps.setString(1, row.player().toString());
            ps.setString(2, row.profileKey());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    stored = true;
                    if (rs.getString(1).equals(row.ledger()) || row.oldLevel() < 0) {
                        known = rs.getDouble(2);
                    }
                }
            }
        }
        try (PreparedStatement ps = tx.connection().prepareStatement(stored
                ? "UPDATE " + t("off_season") + " SET ledger = ?, xp = ? WHERE player_uuid = ? AND profile_key = ?"
                : "INSERT INTO " + t("off_season") + " (ledger, xp, player_uuid, profile_key) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, row.ledger());
            ps.setDouble(2, row.offSeasonXp());
            ps.setString(3, row.player().toString());
            ps.setString(4, row.profileKey());
            ps.executeUpdate();
        }
        return row.offSeasonXp() - known;
    }

    /**
     * Removes a deleted profile from the boards. The final standings of ended seasons stay, and a season reward
     * still waiting on that profile no longer belongs to one (see {@link #claimRewards}).
     */
    public int deleteProfile(Tx tx, String profileKey) throws SQLException {
        try (PreparedStatement ps = tx.connection().prepareStatement("UPDATE " + t("season_results")
                + " SET profile_key = '' WHERE profile_key = ?")) {
            ps.setString(1, profileKey);
            ps.executeUpdate();
        }
        for (String table : List.of("off_season", "changes")) {
            try (PreparedStatement ps = tx.connection().prepareStatement(
                    "DELETE FROM " + t(table) + " WHERE profile_key = ?")) {
                ps.setString(1, profileKey);
                ps.executeUpdate();
            }
        }
        try (PreparedStatement base = tx.connection().prepareStatement(
                "DELETE FROM " + t("season_base") + " WHERE profile_key = ?");
             PreparedStatement ps = tx.connection().prepareStatement(
                     "DELETE FROM " + t("profiles") + " WHERE profile_key = ?")) {
            base.setString(1, profileKey);
            base.executeUpdate();
            ps.setString(1, profileKey);
            return ps.executeUpdate();
        }
    }

    /** Removes one player's line for one profile (a reset), and the changes that waited for it. */
    public void deleteProfile(Tx tx, UUID player, String profileKey) throws SQLException {
        deleteLine(tx, player, profileKey);
        delete(tx, "changes", player, profileKey);
    }

    /** As {@link #deleteProfile}, but keeps the record of the changes, for the reset that is one of them. */
    public void deleteLine(Tx tx, UUID player, String profileKey) throws SQLException {
        for (String table : List.of("season_base", "off_season", "profiles")) {
            delete(tx, table, player, profileKey);
        }
    }

    private void delete(Tx tx, String table, UUID player, String profileKey) throws SQLException {
        try (PreparedStatement ps = tx.connection().prepareStatement(
                "DELETE FROM " + t(table) + " WHERE player_uuid = ? AND profile_key = ?")) {
            ps.setString(1, player.toString());
            ps.setString(2, profileKey);
            ps.executeUpdate();
        }
    }

    /**
     * Takes one player's line for one profile off every board but keeps their season starting point, for a
     * coop member who left: if they come back, their next load writes the line again and the season gain
     * carries on.
     */
    public void hideProfile(Tx tx, UUID player, String profileKey) throws SQLException {
        delete(tx, "profiles", player, profileKey);
        delete(tx, "changes", player, profileKey);
        // they cannot get back to that profile for a reward they already earned with it
        freeRewards(tx, player, profileKey);
    }

    /** A profile the player no longer has: what they won with it does not belong to one any more. */
    public void freeRewards(Tx tx, UUID player, String profileKey) throws SQLException {
        try (PreparedStatement ps = tx.connection().prepareStatement("UPDATE " + t("season_results")
                + " SET profile_key = '' WHERE player_uuid = ? AND profile_key = ?")) {
            ps.setString(1, player.toString());
            ps.setString(2, profileKey);
            ps.executeUpdate();
        }
    }

    /**
     * What a player had on profiles, for a server that no longer has any.
     *
     * @param best    the highest line on a profile, or null
     * @param rewards how many season rewards waited on one; they can be given now
     */
    public record HandedBack(StoredLevel best, int rewards) {
    }

    public HandedBack handBack(Tx tx, UUID player) throws SQLException {
        Seen best = seen(tx, "SELECT updated_at, player_uuid, player_name, profile_key, level, total_xp FROM "
                + t("profiles") + " WHERE player_uuid = ? AND profile_key <> '" + NO_PROFILE
                + "' ORDER BY level DESC, total_xp DESC LIMIT 1", player.toString());
        try (PreparedStatement ps = tx.connection().prepareStatement("UPDATE " + t("season_results")
                + " SET profile_key = '' WHERE player_uuid = ? AND reward_state = 1 AND profile_key NOT IN ('', ?)")) {
            ps.setString(1, player.toString());
            ps.setString(2, NO_PROFILE);
            return new HandedBack(best == null ? null : best.level(), ps.executeUpdate());
        }
    }

    /** Takes a player's places earned with one profile out of the ended seasons (an admin reset). */
    public void deleteResults(Tx tx, UUID player, String profileKey) throws SQLException {
        try (PreparedStatement ps = tx.connection().prepareStatement("DELETE FROM " + t("season_results")
                + " WHERE player_uuid = ? AND profile_key = ?")) {
            ps.setString(1, player.toString());
            ps.setString(2, profileKey);
            ps.executeUpdate();
        }
    }

    // ---- offline players ----

    /** The level of the player with this name (any case), on the profile they last played; null if there is none. */
    public StoredLevel find(Tx tx, String name) throws SQLException {
        // by name only to learn who it is: a profile not played since a name change still has the old name
        StoredLevel named = newest(tx, "LOWER(player_name) = LOWER(?)", name);
        return named == null ? null : find(tx, named.player());
    }

    public StoredLevel find(Tx tx, UUID player) throws SQLException {
        // a line without a profile is from before RoyalSkyblock, and only counts until they have one with a profile
        StoredLevel found = perPlayer.getAsBoolean() ? null
                : newest(tx, "player_uuid = ? AND profile_key <> '" + NO_PROFILE + "'", player.toString());
        if (found == null) {
            found = newest(tx, "player_uuid = ? AND profile_key = '" + NO_PROFILE + "'", player.toString());
        }
        return found == null ? null : new StoredLevel(found.player(), found.name(), found.profileKey(), found.level(),
                found.totalXp(), changes(tx, player, found.profileKey(), true));
    }

    // a reset takes the profile's line away, and is what says that it is still the one they last played
    private StoredLevel newest(Tx tx, String where, String value) throws SQLException {
        Seen line = seen(tx, "SELECT updated_at, player_uuid, player_name, profile_key, level, total_xp FROM "
                + t("profiles") + " WHERE " + where + " ORDER BY updated_at DESC LIMIT 1", value);
        // not one query with UNION: MySQL refuses it when the tables were made with different collations
        Seen reset = seen(tx, "SELECT created_at, player_uuid, player_name, profile_key, 0, 0 FROM "
                + t("changes") + " WHERE kind = 'RESET' AND " + where + " ORDER BY id DESC LIMIT 1", value);
        if (line == null || reset == null) {
            return line != null ? line.level() : reset != null ? reset.level() : null;
        }
        return reset.at() > line.at() ? reset.level() : line.level();
    }

    private record Seen(long at, StoredLevel level) {
    }

    private static Seen seen(Tx tx, String sql, String value) throws SQLException {
        try (PreparedStatement ps = tx.connection().prepareStatement(sql)) {
            ps.setString(1, value);
            try (ResultSet rs = ps.executeQuery()) {
                return !rs.next() ? null : new Seen(rs.getLong(1), new StoredLevel(UUID.fromString(rs.getString(2)),
                        rs.getString(3), rs.getString(4), rs.getInt(5), rs.getDouble(6), List.of()));
            }
        }
    }

    /**
     * Saves a change for a player who is offline. A reset takes the profile off the boards and out of ended seasons
     * at once, and with it every change that was still waiting.
     */
    public void addChange(Tx tx, StoredLevel target, OfflineChange.Kind kind, double amount) throws SQLException {
        if (kind == OfflineChange.Kind.RESET) {
            String ledger = NO_PROFILE.equals(target.profileKey()) ? ledger(tx, target.player(), NO_PROFILE) : null;
            deleteProfile(tx, target.player(), target.profileKey());
            if (ledger != null) {
                // RoyalSkyblock may be added before they are back, and the reset has to find the level then
                try (PreparedStatement ps = tx.connection().prepareStatement("INSERT INTO " + t("off_season")
                        + " (player_uuid, profile_key, ledger, xp) VALUES (?, ?, ?, 0)")) {
                    ps.setString(1, target.player().toString());
                    ps.setString(2, NO_PROFILE);
                    ps.setString(3, ledger);
                    ps.executeUpdate();
                }
            }
            deleteResults(tx, target.player(), target.profileKey());
        }
        long now = now(tx);
        try (PreparedStatement ps = tx.connection().prepareStatement("INSERT INTO " + t("changes")
                + " (player_uuid, profile_key, player_name, kind, amount, applied, created_at, token) "
                + "VALUES (?, ?, ?, ?, ?, 0, ?, ?)")) {
            ps.setString(1, target.player().toString());
            ps.setString(2, target.profileKey());
            ps.setString(3, target.name());
            ps.setString(4, kind.name());
            ps.setDouble(5, amount);
            ps.setLong(6, now);
            ps.setLong(7, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
            ps.executeUpdate();
        }
    }

    /**
     * The changes saved for a profile, oldest first. Those already carried out are still there until the player's
     * saved data is known to have them; {@code waitingOnly} leaves them out.
     */
    public List<OfflineChange> changes(Tx tx, UUID player, String profileKey, boolean waitingOnly) throws SQLException {
        List<OfflineChange> out = new ArrayList<>();
        try (PreparedStatement ps = tx.connection().prepareStatement("SELECT token, kind, amount, created_at FROM " + t("changes")
                + " WHERE player_uuid = ? AND profile_key = ?" + (waitingOnly ? " AND applied = 0" : "")
                + " ORDER BY id")) {
            ps.setString(1, player.toString());
            ps.setString(2, profileKey);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new OfflineChange(rs.getLong(1), OfflineChange.Kind.valueOf(rs.getString(2)),
                            rs.getDouble(3), rs.getLong(4)));
                }
            }
        }
        return out;
    }

    /** Every player with a change waiting, and the profiles it waits on. */
    public Map<UUID, Set<String>> waitingChanges(Tx tx) throws SQLException {
        Map<UUID, Set<String>> out = new HashMap<>();
        try (Statement s = tx.connection().createStatement();
             ResultSet rs = s.executeQuery("SELECT DISTINCT player_uuid, profile_key FROM " + t("changes")
                     + " WHERE applied = 0")) {
            while (rs.next()) {
                out.computeIfAbsent(UUID.fromString(rs.getString(1)), id -> new HashSet<>()).add(rs.getString(2));
            }
        }
        return out;
    }

    /**
     * Records which changes were carried out.
     *
     * @param carriedOut just now, which can be the second time when a crash took back the first
     * @param known      already in the player's data before that
     * @param loaded     in the player's data when it was last loaded. These are dropped, but only a while after they
     *                   were carried out: what eco loads may still be on its way to the disk
     */
    public void settleChanges(Tx tx, Collection<Long> carriedOut, Collection<Long> known, Collection<Long> loaded)
            throws SQLException {
        long now = now(tx);
        for (long id : carriedOut) {
            onChange(tx, "UPDATE " + t("changes") + " SET applied = ? WHERE token = ?", now, id);
        }
        for (long id : known) {
            onChange(tx, "UPDATE " + t("changes") + " SET applied = ? WHERE token = ? AND applied = 0", now, id);
        }
        for (long id : loaded) {
            onChange(tx, "DELETE FROM " + t("changes") + " WHERE applied > 0 AND applied <= ? AND token = ?",
                    now - KEEP_CARRIED_OUT_MILLIS, id);
        }
    }

    private static void onChange(Tx tx, String sql, long time, long id) throws SQLException {
        try (PreparedStatement ps = tx.connection().prepareStatement(sql)) {
            ps.setLong(1, time);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    // ---- paid level-up effects ----

    /** The highest level whose level-up effects ran for this player on any profile. */
    public int paidLevel(Tx tx, UUID player) throws SQLException {
        try (PreparedStatement ps = tx.connection().prepareStatement(
                "SELECT paid_level FROM " + t("players") + " WHERE player_uuid = ?")) {
            ps.setString(1, player.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    /** Raises the paid level; never lowers it. */
    public void raisePaidLevel(Tx tx, UUID player, int level) throws SQLException {
        Connection c = tx.connection();
        try (PreparedStatement ps = c.prepareStatement(tx.dialect().insertIgnore() + " INTO " + t("players")
                + " (player_uuid, paid_level) VALUES (?, 0)")) {
            ps.setString(1, player.toString());
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE " + t("players")
                + " SET paid_level = ? WHERE player_uuid = ? AND paid_level < ?")) {
            ps.setInt(1, level);
            ps.setString(2, player.toString());
            ps.setInt(3, level);
            ps.executeUpdate();
        }
    }

    // ---- seasons ----

    public Season activeSeason(Tx tx) throws SQLException {
        try (Statement s = tx.connection().createStatement();
             ResultSet rs = s.executeQuery("SELECT id, name, started_at, ended_at FROM " + t("seasons")
                     + " WHERE ended_at IS NULL ORDER BY id DESC LIMIT 1")) {
            return rs.next() ? season(rs) : null;
        }
    }

    public Season latestSeason(Tx tx) throws SQLException {
        try (Statement s = tx.connection().createStatement();
             ResultSet rs = s.executeQuery("SELECT id, name, started_at, ended_at FROM " + t("seasons")
                     + " ORDER BY id DESC LIMIT 1")) {
            return rs.next() ? season(rs) : null;
        }
    }

    /** Every season, newest first. */
    public List<Season> seasons(Tx tx) throws SQLException {
        List<Season> out = new ArrayList<>();
        try (Statement s = tx.connection().createStatement();
             ResultSet rs = s.executeQuery("SELECT id, name, started_at, ended_at FROM " + t("seasons")
                     + " ORDER BY id DESC")) {
            while (rs.next()) {
                out.add(season(rs));
            }
        }
        return out;
    }

    /** Makes servers that share a database start and end seasons one at a time. */
    public void lockSeasons(Tx tx) throws SQLException {
        try (Statement s = tx.connection().createStatement();
             ResultSet rs = s.executeQuery("SELECT id FROM " + t("seasons") + tx.dialect().forUpdate())) {
            while (rs.next()) {
                // reading the rows locks them
            }
        }
    }

    public Season startSeason(Tx tx, String name) throws SQLException {
        return startSeason(tx, name, position -> false);
    }

    /** Ends the running season, if any, and starts a new one with every profile's XP as its baseline. */
    public Season startSeason(Tx tx, String name, IntPredicate rewarded) throws SQLException {
        endSeason(tx, rewarded);
        long now = now(tx);
        long id;
        try (PreparedStatement ps = tx.connection().prepareStatement("INSERT INTO " + t("seasons")
                + " (name, started_at) VALUES (?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setLong(2, now);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                id = keys.getLong(1);
            }
        }
        try (PreparedStatement ps = tx.connection().prepareStatement("INSERT INTO " + t("season_base")
                + " (season_id, player_uuid, profile_key, base_xp) SELECT ?, player_uuid, profile_key, total_xp FROM "
                + t("profiles"))) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
        return new Season(id, name, now, null);
    }

    public Season endSeason(Tx tx) throws SQLException {
        return endSeason(tx, position -> false);
    }

    /**
     * Ends the running season and writes its final standings. Returns it, or null when none was running.
     *
     * @param rewarded whether a position has a reward, which then waits for the player
     */
    public Season endSeason(Tx tx, IntPredicate rewarded) throws SQLException {
        lockSeasons(tx);
        Season active = activeSeason(tx);
        if (active == null) {
            return null;
        }
        long now = now(tx);
        try (PreparedStatement ps = tx.connection().prepareStatement("UPDATE " + t("seasons")
                + " SET ended_at = ? WHERE id = ?")) {
            ps.setLong(1, now);
            ps.setLong(2, active.id());
            ps.executeUpdate();
        }
        // freeze the final standings: XP earned after the end never moves the old board
        try (PreparedStatement ps = tx.connection().prepareStatement("UPDATE " + t("season_base")
                + " SET final_xp = (SELECT p.total_xp FROM " + t("profiles") + " p WHERE p.player_uuid = "
                + t("season_base") + ".player_uuid AND p.profile_key = " + t("season_base") + ".profile_key) "
                + "WHERE season_id = ?")) {
            ps.setLong(1, active.id());
            ps.executeUpdate();
        }
        writeResults(tx, active, rewarded);
        return new Season(active.id(), active.name(), active.startedAt(), now);
    }

    private void writeResults(Tx tx, Season season, IntPredicate rewarded) throws SQLException {
        Map<String, SeasonResult> best = new HashMap<>();
        try (PreparedStatement ps = tx.connection().prepareStatement(
                "SELECT p.player_uuid, p.profile_key, p.player_name, b.final_xp - b.base_xp FROM " + t("profiles")
                        + " p JOIN " + t("season_base") + " b ON b.player_uuid = p.player_uuid "
                        + "AND b.profile_key = p.profile_key WHERE b.season_id = ?")) {
            ps.setLong(1, season.id());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    double gain = rs.getDouble(4);
                    String player = rs.getString(1);
                    SeasonResult old = best.get(player);
                    if (gain > 0 && (old == null || gain > old.xp())) {
                        try {
                            best.put(player, new SeasonResult(season.id(), season.name(), UUID.fromString(player),
                                    rs.getString(2), rs.getString(3), 0, gain));
                        } catch (IllegalArgumentException ignored) {
                            // not a uuid: skip the row
                        }
                    }
                }
            }
        }
        List<SeasonResult> ranked = new ArrayList<>(best.values());
        ranked.sort(Comparator.comparingDouble(SeasonResult::xp).reversed()
                .thenComparing(result -> result.player().toString()));
        try (PreparedStatement ps = tx.connection().prepareStatement("INSERT INTO " + t("season_results")
                + " (season_id, player_uuid, profile_key, player_name, position, xp, reward_state) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            int position = 0;
            for (SeasonResult result : ranked) {
                position++;
                ps.setLong(1, season.id());
                ps.setString(2, result.player().toString());
                ps.setString(3, result.profileKey());
                ps.setString(4, result.name());
                ps.setInt(5, position);
                ps.setDouble(6, result.xp());
                ps.setInt(7, rewarded.test(position) ? 1 : 0);
                ps.addBatch();
            }
            if (position > 0) {
                ps.executeBatch();
            }
        }
    }

    /** What {@link #claimRewards} found: rewards to give now, and how many wait on another profile. */
    public record Claim(List<SeasonResult> now, List<SeasonResult> elsewhere) {
    }

    /**
     * Marks the season rewards a player can get on this profile as given and returns them. A reward belongs to the
     * profile that earned it, so nothing earned on one profile is paid out on another. One that belongs to no profile,
     * because it is from before RoyalSkyblock or its profile is gone, needs {@code takesUnowned}.
     *
     * @param payable whether a position has a reward that can be given right now; others keep waiting
     */
    public Claim claimRewards(Tx tx, UUID player, String profileKey, boolean takesUnowned, IntPredicate payable)
            throws SQLException {
        List<SeasonResult> waiting = new ArrayList<>();
        try (PreparedStatement ps = tx.connection().prepareStatement(
                "SELECT r.season_id, s.name, r.profile_key, r.player_name, r.position, r.xp FROM " + t("season_results")
                        + " r JOIN " + t("seasons") + " s ON s.id = r.season_id "
                        + "WHERE r.player_uuid = ? AND r.reward_state = 1 ORDER BY r.season_id")) {
            ps.setString(1, player.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    waiting.add(new SeasonResult(rs.getLong(1), rs.getString(2), player, rs.getString(3),
                            rs.getString(4), rs.getInt(5), rs.getDouble(6)));
                }
            }
        }
        Claim claim = new Claim(new ArrayList<>(), new ArrayList<>());
        for (SeasonResult result : waiting) {
            if (!payable.test(result.position())) {
                continue;
            }
            String key = result.profileKey();
            if (!key.equals(profileKey) && !(takesUnowned && isUnowned(key))) {
                claim.elsewhere().add(result);
            } else if (setRewardState(tx, player, result.seasonId(), 1, 2)) {
                claim.now().add(result);
            }
        }
        return claim;
    }

    /** Whether a season result belongs to none of the player's profiles. */
    public static boolean isUnowned(String profileKey) {
        return profileKey.isEmpty() || profileKey.equals(NO_PROFILE);
    }

    /** Puts back a claimed reward that could not be given. */
    public void releaseReward(Tx tx, UUID player, long seasonId) throws SQLException {
        setRewardState(tx, player, seasonId, 2, 1);
    }

    private boolean setRewardState(Tx tx, UUID player, long seasonId, int from, int to) throws SQLException {
        try (PreparedStatement ps = tx.connection().prepareStatement("UPDATE " + t("season_results")
                + " SET reward_state = ? WHERE season_id = ? AND player_uuid = ? AND reward_state = ?")) {
            ps.setInt(1, to);
            ps.setLong(2, seasonId);
            ps.setString(3, player.toString());
            ps.setInt(4, from);
            return ps.executeUpdate() > 0;
        }
    }

    /** One page of an ended season's final standings. */
    public List<SeasonResult> results(Tx tx, Season season, int offset, int limit) throws SQLException {
        List<SeasonResult> out = new ArrayList<>();
        try (PreparedStatement ps = tx.connection().prepareStatement(
                "SELECT player_uuid, profile_key, player_name, position, xp FROM " + t("season_results")
                        + " WHERE season_id = ? ORDER BY position LIMIT ? OFFSET ?")) {
            ps.setLong(1, season.id());
            ps.setInt(2, limit);
            ps.setInt(3, offset);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new SeasonResult(season.id(), season.name(), UUID.fromString(rs.getString(1)),
                            rs.getString(2), rs.getString(3), rs.getInt(4), rs.getDouble(5)));
                }
            }
        }
        return out;
    }

    private static Season season(ResultSet rs) throws SQLException {
        long ended = rs.getLong(4);
        boolean running = rs.wasNull();
        return new Season(rs.getLong(1), rs.getString(2), rs.getLong(3), running ? null : ended);
    }

    // ---- boards (own connection, any thread) ----

    /**
     * Each player's best profile by total XP. With {@code ironmanOnly}, only Ironman profiles count. A line without a
     * profile counts until the player has one with a profile; on a server without profiles only those lines count.
     */
    public Map<UUID, Double> bestTotals(boolean ironmanOnly) throws SQLException {
        String counts = perPlayer.getAsBoolean() ? "p.profile_key = '" + NO_PROFILE + "'"
                : "(p.profile_key <> '" + NO_PROFILE + "' OR NOT EXISTS (SELECT 1 FROM " + t("profiles")
                + " o WHERE o.player_uuid = p.player_uuid AND o.profile_key <> '" + NO_PROFILE + "'))";
        return read("SELECT p.player_uuid, MAX(p.total_xp) FROM " + t("profiles") + " p WHERE " + counts
                + (ironmanOnly ? " AND p.ironman = 1" : "") + " GROUP BY p.player_uuid", -1);
    }

    /** Each player's best season gain on one profile; for an ended season, the gain when it ended. */
    public Map<UUID, Double> seasonGains(long seasonId) throws SQLException {
        return read("SELECT p.player_uuid, MAX(COALESCE(b.final_xp, p.total_xp) - b.base_xp) FROM " + t("profiles") + " p JOIN "
                + t("season_base") + " b ON b.player_uuid = p.player_uuid AND b.profile_key = p.profile_key "
                + "WHERE b.season_id = ? GROUP BY p.player_uuid", seasonId);
    }

    /**
     * The season board: the running season's gains, or the final standings of an ended one. A season that ended
     * before final standings were written has none, so its gains are worked out instead.
     */
    public Map<UUID, Double> seasonStandings(Season season) throws SQLException {
        if (!season.active()) {
            Map<UUID, Double> results = read("SELECT player_uuid, xp FROM " + t("season_results")
                    + " WHERE season_id = ?", season.id());
            if (!results.isEmpty()) {
                return results;
            }
        }
        return seasonGains(season.id());
    }

    /** A page of a season that ended before final standings were written, from its gains. Names are left empty. */
    public List<SeasonResult> oldResults(Season season, int offset, int limit) throws SQLException {
        boolean written = !db.tx().inTransaction(tx -> results(tx, season, 0, 1)).isEmpty();
        if (written) {
            return List.of(); // just a page past the end
        }
        List<Map.Entry<UUID, Double>> gains = new ArrayList<>(seasonGains(season.id()).entrySet());
        gains.sort(Map.Entry.<UUID, Double>comparingByValue().reversed()
                .thenComparing(entry -> entry.getKey().toString()));
        List<SeasonResult> out = new ArrayList<>();
        for (int i = offset; i < Math.min(gains.size(), offset + limit); i++) {
            out.add(new SeasonResult(season.id(), season.name(), gains.get(i).getKey(), "", "", i + 1,
                    gains.get(i).getValue()));
        }
        return out;
    }

    /** The season to rank: the running one, else the last one. Null when there has never been one. */
    public Season seasonForBoard() throws SQLException {
        return db.tx().inTransaction(tx -> {
            Season active = activeSeason(tx);
            return active != null ? active : latestSeason(tx);
        });
    }

    private Map<UUID, Double> read(String sql, long param) throws SQLException {
        return db.tx().inTransaction(tx -> {
            Map<UUID, Double> out = new HashMap<>();
            try (PreparedStatement ps = tx.connection().prepareStatement(sql)) {
                if (param >= 0) {
                    ps.setLong(1, param);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        double value = rs.getDouble(2);
                        if (value > 0) {
                            try {
                                out.put(UUID.fromString(rs.getString(1)), value);
                            } catch (IllegalArgumentException ignored) {
                                // not a uuid: skip the row
                            }
                        }
                    }
                }
            }
            return out;
        });
    }
}
