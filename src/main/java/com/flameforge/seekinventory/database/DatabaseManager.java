package com.flameforge.seekinventory.database;

import com.flameforge.seekinventory.SeekInventory;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.io.File;
import java.sql.BatchUpdateException;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/**
 * @author Tany天炎
 */
public class DatabaseManager {

    private final SeekInventory plugin;

    private HikariDataSource dataSource;

    private final File databaseFile;

    public static final int BUSY_TIMEOUT_MS = 30000;

    private boolean legacyDriver;

    private int sqliteVersion;

    public DatabaseManager(SeekInventory plugin) {
        this.plugin = plugin;
        this.databaseFile = new File(plugin.getDataFolder(), "snapshots.db");
    }

    public void initialize() {
        try {
            if (!plugin.getDataFolder().exists()) {
                plugin.getDataFolder().mkdirs();
            }

            String jdbcUrl = "jdbc:sqlite:" + databaseFile.getAbsolutePath();
            legacyDriver = needsLegacyPragmas(jdbcUrl);

            HikariConfig config = new HikariConfig();
            config.setJdbcUrl(jdbcUrl);
            config.setDriverClassName("org.sqlite.JDBC");
            config.setMaximumPoolSize(20);
            config.setMinimumIdle(5);
            config.setConnectionTimeout(60000);
            config.setIdleTimeout(600000);
            config.setMaxLifetime(1800000);
            config.setConnectionTestQuery("SELECT 1");
            config.setPoolName("SeekInventory-Pool");

            config.addDataSourceProperty("cachePrepStmts", "true");
            config.addDataSourceProperty("prepStmtCacheSize", "250");
            config.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");

            // SQLite 同时只允许一个写事务，驱动默认只等 3 秒就抛 SQLITE_BUSY，清理任务删旧快照时同一时刻的自动保存会整批失败。
            // WAL 让读不再被写挡住；synchronous=NORMAL 是 WAL 下的推荐值，断电最多丢最后一次提交；busy_timeout 让拿不到写锁时最多等 30 秒
            config.addDataSourceProperty("synchronous", "NORMAL");
            if (!legacyDriver) {
                config.addDataSourceProperty("journal_mode", "WAL");
                config.addDataSourceProperty("busy_timeout", String.valueOf(BUSY_TIMEOUT_MS));
            }

            dataSource = new HikariDataSource(config);

            // 驱动不认识的属性会被静默忽略，读回来确认一下
            checkPragmas();

            createTables();

            plugin.sendMessage(plugin.getLanguageManager().getMessage("console.database-init-success"));

        } catch (Exception e) {
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("console.database-init-failed", placeholders));
            e.printStackTrace();
        }
    }

    private void checkPragmas() {
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement()) {
            try (ResultSet rs = stmt.executeQuery("SELECT sqlite_version()")) {
                sqliteVersion = rs.next() ? parseVersion(rs.getString(1)) : 0;
            }
            String mode;
            try (ResultSet rs = stmt.executeQuery("PRAGMA journal_mode")) {
                mode = rs.next() ? rs.getString(1) : "?";
            }
            if (!"wal".equalsIgnoreCase(mode)) {
                try (ResultSet rs = stmt.executeQuery("PRAGMA journal_mode=WAL")) {
                    mode = rs.next() ? rs.getString(1) : "?";
                }
            }
            int busyTimeout = -1;
            // SQLite 3.7.15 之前没有这个 pragma，老驱动对没有结果的查询直接抛异常
            try (ResultSet rs = stmt.executeQuery("PRAGMA busy_timeout")) {
                busyTimeout = rs.next() ? rs.getInt(1) : -1;
            } catch (SQLException ignored) {
            }
            plugin.getLogger().info("SQLite journal_mode=" + mode + ", busy_timeout=" + busyTimeout + "ms"
                    + (legacyDriver ? " (legacy driver)" : ""));
        } catch (SQLException e) {
            plugin.getLogger().warning("SQLite 设置检查失败: " + e.getMessage());
        }
    }

    // 老版 sqlite-jdbc（如 1.7.10 Uranium 自带的 3.7.2）建连接时把 pragma 放进一个批里执行，journal_mode 有返回结果，
    // 整批报 "query returns results"，连接池起不来。先带上属性单独连一次试，不行就建好连接后再设
    private boolean needsLegacyPragmas(String jdbcUrl) {
        Properties props = new Properties();
        props.setProperty("journal_mode", "WAL");
        props.setProperty("synchronous", "NORMAL");
        props.setProperty("busy_timeout", String.valueOf(BUSY_TIMEOUT_MS));
        try {
            Driver driver = (Driver) Class.forName("org.sqlite.JDBC").getDeclaredConstructor().newInstance();
            try (Connection ignored = driver.connect(jdbcUrl, props)) {
                return false;
            }
        } catch (SQLException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof BatchUpdateException) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private static int parseVersion(String version) {
        if (version == null) {
            return 0;
        }
        String[] parts = version.trim().split("\\.");
        int result = 0;
        for (int i = 0; i < 3; i++) {
            int n = 0;
            if (i < parts.length) {
                try {
                    n = Integer.parseInt(parts[i].replaceAll("[^0-9].*$", ""));
                } catch (NumberFormatException ignored) {
                }
            }
            result = result * 1000 + n;
        }
        return result;
    }

    // ROW_NUMBER() OVER 是 SQLite 3.25 才有的，1.7.10 / 1.12.2 服务端自带的驱动都更老；读不到版本时按支持处理
    public boolean supportsWindowFunctions() {
        return sqliteVersion == 0 || sqliteVersion >= 3025000;
    }

    private void createTables() {
        String createSnapshotsTable = "CREATE TABLE IF NOT EXISTS inventory_snapshots (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "player_name TEXT NOT NULL," +
                "snapshot_type TEXT NOT NULL," +
                "snapshot_data TEXT NOT NULL," +
                "created_at INTEGER NOT NULL" +
                ")";

        String createPlayerTypeIndex = "CREATE INDEX IF NOT EXISTS idx_player_type " +
                "ON inventory_snapshots(player_name, snapshot_type)";

        String createCreatedAtIndex = "CREATE INDEX IF NOT EXISTS idx_created_at " +
                "ON inventory_snapshots(created_at DESC)";

        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement()) {

            stmt.execute(createSnapshotsTable);
            stmt.execute(createPlayerTypeIndex);
            stmt.execute(createCreatedAtIndex);
            plugin.sendMessage(plugin.getLanguageManager().getMessage("console.database-table-created"));

        } catch (SQLException e) {
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("console.database-table-create-failed", placeholders));
            e.printStackTrace();
        }
    }

    public Connection getConnection() throws SQLException {
        if (dataSource == null || dataSource.isClosed()) {
            throw new SQLException(plugin.getLanguageManager().getMessage("database.connection-not-initialized"));
        }
        Connection conn = dataSource.getConnection();
        if (legacyDriver) {
            // 老驱动没有 busy_timeout 这个 pragma，它的 setQueryTimeout 设的就是整个连接的忙等时间（默认 3 秒）
            try (Statement stmt = conn.createStatement()) {
                stmt.setQueryTimeout(BUSY_TIMEOUT_MS / 1000);
            } catch (SQLException ignored) {
            }
        }
        return conn;
    }

    public void close() {
        if (dataSource != null && !dataSource.isClosed()) {
            dataSource.close();
            plugin.sendMessage(plugin.getLanguageManager().getMessage("console.database-closed"));
        }
    }

    public boolean isAvailable() {
        return dataSource != null && !dataSource.isClosed();
    }
}