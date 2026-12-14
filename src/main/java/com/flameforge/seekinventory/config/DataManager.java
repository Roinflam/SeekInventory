package com.flameforge.seekinventory.config;

import com.flameforge.seekinventory.SeekInventory;
import com.flameforge.seekinventory.database.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author Tany天炎
 */
public class DataManager {

    private final SeekInventory plugin;

    private final DatabaseManager databaseManager;

    public static final String TYPE_INVENTORY = "inventory";

    public static final String TYPE_ENDERCHEST = "enderchest";

    public static final String TYPE_CURIOS = "curios";

    private final ConcurrentHashMap<String, LinkedHashMap<Long, String>> snapshotListCache;

    private final ConcurrentHashMap<String, Integer> snapshotCountCache;

    private static final long CACHE_EXPIRE_TIME = 60000;

    private final ConcurrentHashMap<String, Long> cacheTimestamp;

    public DataManager(SeekInventory plugin) {
        this.plugin = plugin;
        this.databaseManager = new DatabaseManager(plugin);
        this.snapshotListCache = new ConcurrentHashMap<>();
        this.snapshotCountCache = new ConcurrentHashMap<>();
        this.cacheTimestamp = new ConcurrentHashMap<>();
    }

    public void initialize() {
        databaseManager.initialize();
    }

    public boolean saveSnapshot(String playerName, String type, String snapshotData) {
        String sql = "INSERT INTO inventory_snapshots (player_name, snapshot_type, snapshot_data, created_at) " +
                "VALUES (?, ?, ?, ?)";

        Connection conn = null;
        PreparedStatement stmt = null;

        try {
            conn = databaseManager.getConnection();
            stmt = conn.prepareStatement(sql);

            stmt.setString(1, playerName);
            stmt.setString(2, type);
            stmt.setString(3, snapshotData);
            stmt.setLong(4, System.currentTimeMillis() / 1000);
            stmt.executeUpdate();

            invalidateCache(playerName, type);

            return true;

        } catch (SQLException e) {
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("snapshot.save-failed", placeholders));
            e.printStackTrace();
            return false;
        } finally {
            if (stmt != null) {
                try {
                    stmt.close();
                } catch (SQLException ignored) {
                }
            }
            if (conn != null) {
                try {
                    conn.close();
                } catch (SQLException ignored) {
                }
            }
        }
    }

    // 每批一个短事务，批与批之间放开写锁，同时进行的自动保存能插进来
    private static final int CLEAN_BATCH_SIZE = 500;

    // 先只读查出要删的 id（不占写锁）再分批删；一条 DELETE 带逐行相关子查询会一直占着写锁，同时的自动保存会整批报 SQLITE_BUSY。
    // 每个（玩家, 类型）保留最新的 maxSnapshots 条，同一秒的多条按 id 排，不然同秒记录跨过上限时会被一起删掉
    public void cleanAllOldSnapshots() {
        int maxSnapshots = plugin.getConfigManager().getMaxSnapshots();

        String sql = "SELECT id FROM (" +
                "SELECT id, ROW_NUMBER() OVER (" +
                "PARTITION BY player_name, snapshot_type ORDER BY created_at DESC, id DESC" +
                ") AS rn FROM inventory_snapshots" +
                ") WHERE rn > ?";

        try (Connection conn = databaseManager.getConnection()) {
            List<Long> ids = new ArrayList<>();
            if (databaseManager.supportsWindowFunctions()) {
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setInt(1, maxSnapshots);
                    try (ResultSet rs = stmt.executeQuery()) {
                        while (rs.next()) {
                            ids.add(rs.getLong(1));
                        }
                    }
                }
            } else {
                // 老 SQLite 没有窗口函数：同样的排序取出来，在这边按（玩家, 类型）数
                String scanSql = "SELECT id, player_name, snapshot_type FROM inventory_snapshots " +
                        "ORDER BY player_name, snapshot_type, created_at DESC, id DESC";
                try (PreparedStatement stmt = conn.prepareStatement(scanSql);
                     ResultSet rs = stmt.executeQuery()) {
                    String lastPlayer = null;
                    String lastType = null;
                    int rank = 0;
                    while (rs.next()) {
                        String player = rs.getString(2);
                        String type = rs.getString(3);
                        if (Objects.equals(player, lastPlayer) && Objects.equals(type, lastType)) {
                            rank++;
                        } else {
                            lastPlayer = player;
                            lastType = type;
                            rank = 1;
                        }
                        if (rank > maxSnapshots) {
                            ids.add(rs.getLong(1));
                        }
                    }
                }
            }

            int deleted = deleteSnapshotsByIds(conn, ids);

            if (deleted > 0) {
                Map<String, String> placeholders = new HashMap<>();
                placeholders.put("count", String.valueOf(deleted));
                plugin.sendMessage(plugin.getLanguageManager().getMessage("snapshot.clean-success", placeholders));

                clearAllCache();
            }

        } catch (SQLException e) {
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("snapshot.clean-old-failed", placeholders));
        }
    }

    // 中途失败只回滚当前批并抛出，已提交的批不撤（本来就是要删的）
    private int deleteSnapshotsByIds(Connection conn, List<Long> ids) throws SQLException {
        if (ids.isEmpty()) {
            return 0;
        }
        int deleted = 0;
        boolean autoCommit = conn.getAutoCommit();
        try (PreparedStatement stmt = conn.prepareStatement("DELETE FROM inventory_snapshots WHERE id = ?")) {
            conn.setAutoCommit(false);
            for (int from = 0; from < ids.size(); from += CLEAN_BATCH_SIZE) {
                int to = Math.min(ids.size(), from + CLEAN_BATCH_SIZE);
                for (int i = from; i < to; i++) {
                    stmt.setLong(1, ids.get(i));
                    stmt.addBatch();
                }
                for (int n : stmt.executeBatch()) {
                    if (n > 0) {
                        deleted += n;
                    }
                }
                conn.commit();
            }
        } catch (SQLException e) {
            try {
                conn.rollback();
            } catch (SQLException ignored) {
            }
            throw e;
        } finally {
            conn.setAutoCommit(autoCommit);
        }
        return deleted;
    }

    public void cleanExpiredSnapshots(int days) {
        long cutoffTimestamp = (System.currentTimeMillis() / 1000) - ((long) days * 24 * 60 * 60);

        // 同上：先只读查出 id 再分批删，不长时间占写锁
        String sql = "SELECT id FROM inventory_snapshots WHERE created_at < ?";

        try (Connection conn = databaseManager.getConnection()) {
            List<Long> ids = new ArrayList<>();
            try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                stmt.setLong(1, cutoffTimestamp);
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        ids.add(rs.getLong(1));
                    }
                }
            }
            int deleted = deleteSnapshotsByIds(conn, ids);

            if (deleted > 0) {
                Map<String, String> placeholders = new HashMap<>();
                placeholders.put("count", String.valueOf(deleted));
                placeholders.put("days", String.valueOf(days));
                plugin.sendMessage(plugin.getLanguageManager().getMessage("snapshot.clean-expired-success", placeholders));

                clearAllCache();
            }

        } catch (SQLException e) {
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("snapshot.clean-expired-failed", placeholders));
        }
    }

    public LinkedHashMap<Long, String> getSnapshots(String playerName, String type) {
        String cacheKey = playerName + "_" + type;

        if (isCacheValid(cacheKey)) {
            LinkedHashMap<Long, String> cached = snapshotListCache.get(cacheKey);
            if (cached != null) {
                return new LinkedHashMap<>(cached);
            }
        }

        LinkedHashMap<Long, String> snapshots = new LinkedHashMap<>();

        String sql = "SELECT created_at, snapshot_data FROM inventory_snapshots " +
                "WHERE player_name = ? AND snapshot_type = ? " +
                "ORDER BY created_at DESC";

        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            stmt.setString(1, playerName);
            stmt.setString(2, type);

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    long timestamp = rs.getLong("created_at");
                    String data = rs.getString("snapshot_data");
                    snapshots.put(timestamp, data);
                }
            }

            snapshotListCache.put(cacheKey, snapshots);
            cacheTimestamp.put(cacheKey, System.currentTimeMillis());

        } catch (SQLException e) {
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("snapshot.get-list-failed", placeholders));
            e.printStackTrace();
        }

        return snapshots;
    }

    public String getSnapshot(String playerName, String type, int index) {
        String sql = "SELECT snapshot_data FROM inventory_snapshots " +
                "WHERE player_name = ? AND snapshot_type = ? " +
                "ORDER BY created_at DESC " +
                "LIMIT 1 OFFSET ?";

        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            stmt.setString(1, playerName);
            stmt.setString(2, type);
            stmt.setInt(3, index);

            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getString("snapshot_data");
                }
            }

        } catch (SQLException e) {
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("snapshot.get-snapshot-failed", placeholders));
            e.printStackTrace();
        }

        return null;
    }

    public int getSnapshotCount(String playerName, String type) {
        String cacheKey = playerName + "_" + type;

        if (isCacheValid(cacheKey)) {
            Integer cached = snapshotCountCache.get(cacheKey);
            if (cached != null) {
                return cached;
            }
        }

        String sql = "SELECT COUNT(*) FROM inventory_snapshots " +
                "WHERE player_name = ? AND snapshot_type = ?";

        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            stmt.setString(1, playerName);
            stmt.setString(2, type);

            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    int count = rs.getInt(1);
                    snapshotCountCache.put(cacheKey, count);
                    cacheTimestamp.put(cacheKey, System.currentTimeMillis());
                    return count;
                }
            }

        } catch (SQLException e) {
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("snapshot.get-count-failed", placeholders));
        }

        return 0;
    }

    private boolean isCacheValid(String cacheKey) {
        Long timestamp = cacheTimestamp.get(cacheKey);
        if (timestamp == null) {
            return false;
        }
        return (System.currentTimeMillis() - timestamp) < CACHE_EXPIRE_TIME;
    }

    private void invalidateCache(String playerName, String type) {
        String cacheKey = playerName + "_" + type;
        snapshotListCache.remove(cacheKey);
        snapshotCountCache.remove(cacheKey);
        cacheTimestamp.remove(cacheKey);
    }

    public void clearAllCache() {
        snapshotListCache.clear();
        snapshotCountCache.clear();
        cacheTimestamp.clear();
        plugin.sendMessage(plugin.getLanguageManager().getMessage("snapshot.cache-cleared"));
    }

    public void close() {
        databaseManager.close();
    }

    public DatabaseManager getDatabaseManager() {
        return databaseManager;
    }
}
