package com.mystipixel.royallevels.storage;

import com.mystipixel.royalcommon.storage.Dialect;
import com.mystipixel.royalcommon.storage.Tx;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Every query the plugin runs. Write methods take an open {@link Tx} and do nothing outside it, so a
 * retried transaction is safe. The leaderboard reads use their own connection, since eco calls them
 * off the main thread on its own schedule.
 */
public final class Store {

    private final Database db;

    public Store(Database db) {
        this.db = db;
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
     * point, so XP from a new track, a changed tier-xp or an admin does not count as season progress.
     */
    public void saveProfile(Tx tx, ProfileRow row) throws SQLException {
        Connection c = tx.connection();
        long now = now(tx);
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
            if (row.offSeasonXp() != 0) {
                try (PreparedStatement ps = c.prepareStatement("UPDATE " + t("season_base")
                        + " SET base_xp = base_xp + ? WHERE season_id = ? AND player_uuid = ? AND profile_key = ?")) {
                    ps.setDouble(1, row.offSeasonXp());
                    ps.setLong(2, season.id());
                    ps.setString(3, row.player().toString());
                    ps.setString(4, row.profileKey());
                    ps.executeUpdate();
                }
            }
        }
    }

    /** Removes a deleted profile from every board. */
    public int deleteProfile(Tx tx, String profileKey) throws SQLException {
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

    /** Removes one player's line for one profile (a reset). */
    public void deleteProfile(Tx tx, UUID player, String profileKey) throws SQLException {
        try (PreparedStatement base = tx.connection().prepareStatement(
                "DELETE FROM " + t("season_base") + " WHERE player_uuid = ? AND profile_key = ?");
             PreparedStatement ps = tx.connection().prepareStatement(
                     "DELETE FROM " + t("profiles") + " WHERE player_uuid = ? AND profile_key = ?")) {
            for (PreparedStatement statement : new PreparedStatement[]{base, ps}) {
                statement.setString(1, player.toString());
                statement.setString(2, profileKey);
                statement.executeUpdate();
            }
        }
    }

    /**
     * Takes one player's line for one profile off every board but keeps their season starting point, for a
     * coop member who left: if they come back, their next load writes the line again and the season gain
     * carries on.
     */
    public void hideProfile(Tx tx, UUID player, String profileKey) throws SQLException {
        try (PreparedStatement ps = tx.connection().prepareStatement(
                "DELETE FROM " + t("profiles") + " WHERE player_uuid = ? AND profile_key = ?")) {
            ps.setString(1, player.toString());
            ps.setString(2, profileKey);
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

    /** Ends the running season, if any, and starts a new one with every profile's XP as its baseline. */
    public Season startSeason(Tx tx, String name) throws SQLException {
        long now = now(tx);
        endSeason(tx);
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

    /** Ends the running season. Returns it, or null when none was running. */
    public Season endSeason(Tx tx) throws SQLException {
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
        return new Season(active.id(), active.name(), active.startedAt(), now);
    }

    private static Season season(ResultSet rs) throws SQLException {
        long ended = rs.getLong(4);
        boolean running = rs.wasNull();
        return new Season(rs.getLong(1), rs.getString(2), rs.getLong(3), running ? null : ended);
    }

    // ---- boards (own connection, any thread) ----

    /** Each player's best profile by total XP. With {@code ironmanOnly}, only Ironman profiles count. */
    public Map<UUID, Double> bestTotals(boolean ironmanOnly) throws SQLException {
        return read("SELECT player_uuid, MAX(total_xp) FROM " + t("profiles")
                + (ironmanOnly ? " WHERE ironman = 1" : "") + " GROUP BY player_uuid", -1);
    }

    /** Each player's best season gain on one profile; for an ended season, the gain when it ended. */
    public Map<UUID, Double> seasonGains(long seasonId) throws SQLException {
        return read("SELECT p.player_uuid, MAX(COALESCE(b.final_xp, p.total_xp) - b.base_xp) FROM " + t("profiles") + " p JOIN "
                + t("season_base") + " b ON b.player_uuid = p.player_uuid AND b.profile_key = p.profile_key "
                + "WHERE b.season_id = ? GROUP BY p.player_uuid", seasonId);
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
