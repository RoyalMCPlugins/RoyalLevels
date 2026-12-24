package com.mystipixel.royallevels.storage;

import com.mystipixel.royalcommon.storage.Dialect;
import com.mystipixel.royalcommon.storage.SchemaVersion;
import com.mystipixel.royalcommon.storage.TxRunner;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.configuration.ConfigurationSection;

import java.io.File;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Properties;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Connection pool and schema. SQLite by default (one connection), MySQL or MariaDB for a network. */
public final class Database implements AutoCloseable {

    public static final int SCHEMA_VERSION = 1;
    /** MySQL 8 refuses a password login over a plain connection without allowPublicKeyRetrieval. */
    static final String DEFAULT_MYSQL_PROPERTIES = "useSSL=false&allowPublicKeyRetrieval=true";
    private static final Pattern PREFIX = Pattern.compile("[a-z][a-z0-9_]{0,15}");

    private final HikariDataSource pool;
    private final TxRunner tx;
    private final String prefix;

    private Database(HikariDataSource pool, TxRunner tx, String prefix) {
        this.pool = pool;
        this.tx = tx;
        this.prefix = prefix;
    }

    /**
     * Opens the pool and brings the schema up to date. Every failure, including Hikari's
     * PoolInitializationException and a schema newer than this version, comes out as an SQLException.
     */
    public static Database open(File dataFolder, ConfigurationSection config, Logger logger) throws SQLException {
        try {
            return openOrThrow(dataFolder, config, logger);
        } catch (SQLException e) {
            throw e;
        } catch (RuntimeException e) {
            Throwable cause = e.getCause() != null && e.getCause().getMessage() != null ? e.getCause() : e;
            throw new SQLException(cause.getMessage() != null ? cause.getMessage() : e.toString(), e);
        }
    }

    private static Database openOrThrow(File dataFolder, ConfigurationSection config, Logger logger) throws SQLException {
        String type = config == null ? "sqlite" : config.getString("type", "sqlite").toLowerCase(Locale.ROOT);
        String prefix = config == null ? "rl" : config.getString("table-prefix", "rl").toLowerCase(Locale.ROOT);
        if (!PREFIX.matcher(prefix).matches()) {
            logger.warning("storage.table-prefix '" + prefix + "' is not a plain name; using 'rl'.");
            prefix = "rl";
        }
        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("RoyalLevels");
        if (type.equals("mysql") || type.equals("mariadb")) {
            ConfigurationSection my = config.getConfigurationSection("mysql");
            String host = my == null ? "localhost" : my.getString("host", "localhost");
            int port = my == null ? 3306 : my.getInt("port", 3306);
            String database = my == null ? "royallevels" : my.getString("database", "royallevels");
            String props = my == null ? DEFAULT_MYSQL_PROPERTIES : my.getString("properties", DEFAULT_MYSQL_PROPERTIES);
            load("com.mysql.cj.jdbc.Driver", logger);
            hikari.setJdbcUrl("jdbc:mysql://" + host + ":" + port + "/" + database + "?" + props);
            hikari.setDriverClassName("com.mysql.cj.jdbc.Driver");
            hikari.setUsername(my == null ? "root" : my.getString("username", "root"));
            hikari.setPassword(my == null ? "" : my.getString("password", ""));
            hikari.setMaximumPoolSize(Math.max(2, my == null ? 4 : my.getInt("pool-size", 4)));
        } else {
            if (!dataFolder.exists() && !dataFolder.mkdirs()) {
                logger.warning("Could not create " + dataFolder);
            }
            String fileName = config == null ? "levels.db" : config.getString("sqlite-file", "levels.db");
            File file = new File(dataFolder, fileName);
            load("org.sqlite.JDBC", logger);
            hikari.setJdbcUrl("jdbc:sqlite:" + file.getAbsolutePath());
            hikari.setDriverClassName("org.sqlite.JDBC");
            hikari.setMaximumPoolSize(1);
            Properties props = new Properties();
            props.setProperty("journal_mode", "WAL");
            props.setProperty("busy_timeout", "5000");
            hikari.setDataSourceProperties(props);
        }
        HikariDataSource pool = new HikariDataSource(hikari);
        try {
            TxRunner runner = new TxRunner(pool);
            Database db = new Database(pool, runner, prefix);
            db.migrate();
            return db;
        } catch (SQLException | RuntimeException e) {
            pool.close();
            throw e;
        }
    }

    /** For tests: an already configured data source. */
    public static Database of(HikariDataSource pool, String prefix) throws SQLException {
        Database db = new Database(pool, new TxRunner(pool), prefix);
        db.migrate();
        return db;
    }

    private static void load(String driver, Logger logger) {
        try {
            Class.forName(driver, true, Database.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            logger.warning("JDBC driver not on the classpath: " + driver);
        }
    }

    private void migrate() throws SQLException {
        new SchemaVersion(tx, prefix).ensure(SCHEMA_VERSION, (connection, dialect, from, to) -> {
            if (from < 1) {
                createV1(connection, dialect);
            }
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
        pool.close();
    }
}
