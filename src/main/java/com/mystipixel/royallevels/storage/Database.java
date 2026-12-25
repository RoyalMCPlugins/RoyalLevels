package com.mystipixel.royallevels.storage;

import com.mystipixel.royalcommon.storage.DatabaseSettings;
import com.mystipixel.royalcommon.storage.Dialect;
import com.mystipixel.royalcommon.storage.SchemaVersion;
import com.mystipixel.royalcommon.storage.TxRunner;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Connection pool and schema. SQLite by default (one connection), MySQL or MariaDB for a network. */
public final class Database implements AutoCloseable {

    public static final int SCHEMA_VERSION = 1;
    /** MySQL 8 refuses a password login over a plain connection without allowPublicKeyRetrieval. */
    static final String DEFAULT_MYSQL_PROPERTIES = "useSSL=false&allowPublicKeyRetrieval=true";
    private static final Pattern PREFIX = Pattern.compile("[a-z][a-z0-9_]{0,15}");

    private final AutoCloseable pool;
    private final TxRunner tx;
    private final String prefix;

    private Database(AutoCloseable pool, TxRunner tx, String prefix) {
        this.pool = pool;
        this.tx = tx;
        this.prefix = prefix;
    }

    /**
     * Opens the database that {@code storage} in config.yml asks for. The file is read here with Bukkit's own
     * parser: eco's config, turned into a Bukkit one, does not have its nested sections, so every server used to
     * get the default levels.db whatever the settings said.
     */
    public static Database openConfigured(File dataFolder, Logger logger) throws SQLException {
        YamlConfiguration config = new YamlConfiguration();
        try {
            config.load(new File(dataFolder, "config.yml"));
        } catch (IOException | InvalidConfigurationException e) {
            throw new SQLException("config.yml could not be read: " + e.getMessage(), e);
        }
        ConfigurationSection storage = config.getConfigurationSection("storage");
        Database db = open(dataFolder, storage, logger);
        if (storage != null && new File(dataFolder, "levels.db").isFile()
                && !(db.dialect() == Dialect.SQLITE && db.prefix().equals("rl")
                && storage.getString("sqlite-file", "levels.db").equals("levels.db"))) {
            logger.warning("RoyalLevels 2026.52.0 ignored the storage settings and used levels.db. They are used now, "
                    + "so seasons and leaderboard lines in levels.db no longer show; players get their line back when "
                    + "they join. Move levels.db out of the folder to stop this message.");
        }
        return db;
    }

    /**
     * Opens the pool through royal-common's opener (the same SQLite durability settings and MySQL lock timeout
     * as the other Royal plugins) and brings the schema up to date. Every failure comes out as an SQLException:
     * a database that cannot be reached, a schema newer than this version, or an unknown {@code storage.type},
     * which must not fall back to SQLite, since a network server would then get its own separate boards.
     */
    public static Database open(File dataFolder, ConfigurationSection config, Logger logger) throws SQLException {
        String prefix = config == null ? "rl" : config.getString("table-prefix", "rl").toLowerCase(Locale.ROOT);
        if (!PREFIX.matcher(prefix).matches()) {
            logger.warning("storage.table-prefix '" + prefix + "' is not a plain name; using 'rl'.");
            prefix = "rl";
        }
        if (!dataFolder.exists() && !dataFolder.mkdirs()) {
            logger.warning("Could not create " + dataFolder);
        }
        com.mystipixel.royalcommon.storage.Database common = null;
        try {
            DatabaseSettings settings = DatabaseSettings.from(config)
                    .poolName("RoyalLevels")
                    .sqliteFile("levels.db")
                    .mysqlDatabase("royallevels")
                    .mysqlPoolSize(4)
                    .mysqlProperties(DEFAULT_MYSQL_PROPERTIES)
                    .mysqlMinPoolSize(2)
                    .build();
            common = com.mystipixel.royalcommon.storage.Database.open(settings, dataFolder, logger);
            Database db = new Database(common, common.tx(), prefix);
            db.migrate();
            return db;
        } catch (SQLException | RuntimeException e) {
            if (common != null) {
                common.close();
            }
            throw e instanceof SQLException sql ? sql : new SQLException(e.getMessage(), e);
        }
    }

    /** For tests: an already configured data source. */
    public static Database of(HikariDataSource pool, String prefix) throws SQLException {
        Database db = new Database(pool, new TxRunner(pool), prefix);
        db.migrate();
        return db;
    }

    private void migrate() throws SQLException {
        new SchemaVersion(tx, prefix).ensure(SCHEMA_VERSION, (connection, dialect, from, to) -> {
            if (from < 1) {
                createV1(connection, dialect);
            }
        });
        createSeasonResults();
        createLaterTables();
    }

    /**
     * The final standings of ended seasons. Added to the first schema without a new schema version, so going back
     * to an older jar still opens the database.
     */
    private void createSeasonResults() throws SQLException {
        tx.inTransaction(t -> {
            try (Statement s = t.connection().createStatement()) {
                // reward_state: 0 = nothing to give, 1 = waiting for the player, 2 = given
                s.executeUpdate("CREATE TABLE IF NOT EXISTS " + t("season_results") + " ("
                        + "season_id BIGINT NOT NULL, player_uuid CHAR(36) NOT NULL, profile_key VARCHAR(64) NOT NULL, "
                        + "player_name VARCHAR(32) NOT NULL, position INT NOT NULL, xp DOUBLE NOT NULL, "
                        + "reward_state INT NOT NULL DEFAULT 0, PRIMARY KEY (season_id, player_uuid))");
            }
            return null;
        });
    }

    /** Added without a new schema version as well. */
    private void createLaterTables() throws SQLException {
        String id = dialect() == Dialect.MYSQL ? "BIGINT PRIMARY KEY AUTO_INCREMENT" : "INTEGER PRIMARY KEY AUTOINCREMENT";
        tx.inTransaction(t -> {
            try (Statement s = t.connection().createStatement()) {
                // the off-season XP already taken out of the season starting points, per profile
                s.executeUpdate("CREATE TABLE IF NOT EXISTS " + t("off_season") + " ("
                        + "player_uuid CHAR(36) NOT NULL, profile_key VARCHAR(64) NOT NULL, ledger VARCHAR(32) NOT NULL, "
                        + "xp DOUBLE NOT NULL, PRIMARY KEY (player_uuid, profile_key))");
                // changes to offline players. applied: 0 = waiting, else when it was carried out. id only gives the order
                s.executeUpdate("CREATE TABLE IF NOT EXISTS " + t("changes") + " ("
                        + "id " + id + ", token BIGINT NOT NULL UNIQUE, player_uuid CHAR(36) NOT NULL, "
                        + "profile_key VARCHAR(64) NOT NULL, player_name VARCHAR(32) NOT NULL, "
                        + "kind VARCHAR(16) NOT NULL, amount DOUBLE NOT NULL, applied BIGINT NOT NULL DEFAULT 0, created_at BIGINT NOT NULL)");
            }
            return null;
        });
    }

    private void createV1(Connection connection, Dialect dialect) throws SQLException {
        String id = dialect == Dialect.MYSQL ? "BIGINT PRIMARY KEY AUTO_INCREMENT" : "INTEGER PRIMARY KEY AUTOINCREMENT";
        try (Statement s = connection.createStatement()) {
            // one row per player profile: the leaderboard reads these
            s.executeUpdate("CREATE TABLE IF NOT EXISTS " + t("profiles") + " ("
                    + "player_uuid CHAR(36) NOT NULL, profile_key VARCHAR(64) NOT NULL, player_name VARCHAR(32) NOT NULL, "
                    + "ironman INT NOT NULL DEFAULT 0, level INT NOT NULL, total_xp DOUBLE NOT NULL, "
                    + "updated_at BIGINT NOT NULL, PRIMARY KEY (player_uuid, profile_key))");
            // the highest level whose level-up effects ran for the player, across all their profiles
            s.executeUpdate("CREATE TABLE IF NOT EXISTS " + t("players") + " ("
                    + "player_uuid CHAR(36) NOT NULL PRIMARY KEY, paid_level INT NOT NULL)");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS " + t("seasons") + " ("
                    + "id " + id + ", name VARCHAR(64) NOT NULL, started_at BIGINT NOT NULL, ended_at BIGINT)");
            // each profile's total XP when the season started (or when it was first seen during it)
            s.executeUpdate("CREATE TABLE IF NOT EXISTS " + t("season_base") + " ("
                    + "season_id BIGINT NOT NULL, player_uuid CHAR(36) NOT NULL, profile_key VARCHAR(64) NOT NULL, "
                    + "base_xp DOUBLE NOT NULL, final_xp DOUBLE NULL, PRIMARY KEY (season_id, player_uuid, profile_key))");
        }
    }

    public String t(String name) {
        return prefix + "_" + name;
    }

    public String prefix() {
        return prefix;
    }

    public TxRunner tx() {
        return tx;
    }

    public Dialect dialect() {
        return tx.dialect();
    }

    @Override
    public void close() {
        try {
            pool.close();
        } catch (Exception e) {
            throw new IllegalStateException("Could not close the database", e);
        }
    }
}
