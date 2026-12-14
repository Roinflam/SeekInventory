package com.flameforge.seekinventory.claim;

import com.flameforge.seekinventory.SeekInventory;
import com.flameforge.seekinventory.config.DataManager;
import com.flameforge.seekinventory.database.DatabaseManager;
import org.bukkit.Bukkit;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import pers.tany.yukinoaapi.interfacepart.scheduler.IScheduler;
import pers.tany.yukinoaapi.interfacepart.item.IItem;
import pers.tany.yukinoaapi.interfacepart.serializer.ISerializer;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * 额度按次数算，但同一份快照的同一个槽位在 claim_taken 里唯一，重开界面也领不到第二次。
 * 扣减在内存里同步完成、异步落库：扣完到落库之间崩服会丢这次扣减（多领一件），窗口只有几毫秒，可以接受。
 * 带数据库读写的方法都要在异步线程调用，tryConsume 可以在主线程调。
 *
 * @author Tany天炎
 */
public class ClaimManager {

    private final SeekInventory plugin;

    private final DatabaseManager databaseManager;

    private final ConcurrentHashMap<String, ClaimGrant> grants = new ConcurrentHashMap<>();

    private final ConcurrentHashMap<String, Set<Integer>> takenCache = new ConcurrentHashMap<>();

    public enum ConsumeResult {
        SUCCESS,
        NO_GRANT,
        EXPIRED,
        EXHAUSTED,
        ALREADY_TAKEN
    }

    public static class SnapshotEntry {

        private final long id;

        private final String playerName;

        private final String type;

        private final long createdAt;

        // 列表查询时为 null，按 ID 查询时才有
        private final String data;

        public SnapshotEntry(long id, String playerName, String type, long createdAt, String data) {
            this.id = id;
            this.playerName = playerName;
            this.type = type;
            this.createdAt = createdAt;
            this.data = data;
        }

        public long getId() {
            return id;
        }

        public String getPlayerName() {
            return playerName;
        }

        public String getType() {
            return type;
        }

        public long getCreatedAt() {
            return createdAt;
        }

        public String getData() {
            return data;
        }
    }

    public ClaimManager(SeekInventory plugin) {
        this.plugin = plugin;
        this.databaseManager = plugin.getDataManager().getDatabaseManager();
    }

    public void initialize() {
        createTables();
        loadGrants();
    }

    private void createTables() {
        String createGrants = "CREATE TABLE IF NOT EXISTS claim_grants (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "player_name TEXT NOT NULL," +
                "grant_type TEXT NOT NULL," +
                "remaining INTEGER NOT NULL," +
                "total INTEGER NOT NULL," +
                "granter TEXT NOT NULL," +
                "created_at INTEGER NOT NULL," +
                "expire_at INTEGER NOT NULL," +
                "UNIQUE(player_name, grant_type)" +
                ")";

        String createTaken = "CREATE TABLE IF NOT EXISTS claim_taken (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "player_name TEXT NOT NULL," +
                "snapshot_id INTEGER NOT NULL," +
                "slot INTEGER NOT NULL," +
                "taken_at INTEGER NOT NULL," +
                "UNIQUE(player_name, snapshot_id, slot)" +
                ")";

        String createLogs = "CREATE TABLE IF NOT EXISTS claim_logs (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "player_name TEXT NOT NULL," +
                "grant_type TEXT NOT NULL," +
                "snapshot_id INTEGER NOT NULL," +
                "snapshot_time INTEGER NOT NULL," +
                "item_summary TEXT NOT NULL," +
                "item_count INTEGER NOT NULL," +
                "remaining_after INTEGER NOT NULL," +
                "claimed_at INTEGER NOT NULL," +
                "reported INTEGER NOT NULL DEFAULT 0" +
                ")";

        String idxTaken = "CREATE INDEX IF NOT EXISTS idx_claim_taken_lookup " +
                "ON claim_taken(player_name, snapshot_id)";
        String idxLogsPlayer = "CREATE INDEX IF NOT EXISTS idx_claim_logs_player " +
                "ON claim_logs(player_name, claimed_at DESC)";
        String idxLogsReported = "CREATE INDEX IF NOT EXISTS idx_claim_logs_reported " +
                "ON claim_logs(reported)";

        try (Connection conn = databaseManager.getConnection();
             Statement stmt = conn.createStatement()) {

            stmt.execute(createGrants);
            stmt.execute(createTaken);
            stmt.execute(createLogs);
            stmt.execute(idxTaken);
            stmt.execute(idxLogsPlayer);
            stmt.execute(idxLogsReported);

            plugin.sendMessage(plugin.getLanguageManager().getMessage("claim.table-created"));

        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.table-create-failed", ph));
        }
    }

    private void loadGrants() {
        String sql = "SELECT player_name, grant_type, remaining, total, granter, created_at, expire_at " +
                "FROM claim_grants WHERE expire_at > ? AND remaining > 0";

        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            stmt.setLong(1, now());

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    ClaimGrant grant = new ClaimGrant(
                            rs.getString("player_name"),
                            rs.getString("grant_type"),
                            rs.getInt("remaining"),
                            rs.getInt("total"),
                            rs.getString("granter"),
                            rs.getLong("created_at"),
                            rs.getLong("expire_at"));
                    grants.put(key(grant.getPlayerName(), grant.getGrantType()), grant);
                }
            }

            Map<String, String> ph = new HashMap<>();
            ph.put("count", String.valueOf(grants.size()));
            plugin.sendMessage(plugin.getLanguageManager().getMessage("claim.grants-loaded", ph));

        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.grants-load-failed", ph));
        }
    }

    // 同一玩家同一类型重复发放：次数累加，过期时间取较晚的
    public ClaimGrant grant(String playerName, String type, int count, int hours, String granter) {
        String cacheKey = key(playerName, type);
        long current = now();
        long newExpire = current + (long) hours * 3600L;

        synchronized (grants) {
            ClaimGrant exist = grants.get(cacheKey);

            int newRemaining;
            int newTotal;
            long createdAt;
            long expireAt;

            if (exist != null && !exist.isExpired()) {
                newRemaining = exist.getRemaining() + count;
                newTotal = exist.getTotal() + count;
                createdAt = exist.getCreatedAt();
                expireAt = Math.max(exist.getExpireAt(), newExpire);
            } else {
                newRemaining = count;
                newTotal = count;
                createdAt = current;
                expireAt = newExpire;
            }

            // 用 INSERT OR REPLACE 不用 UPSERT，较老的 sqlite-jdbc 不支持
            String sql = "INSERT OR REPLACE INTO claim_grants " +
                    "(player_name, grant_type, remaining, total, granter, created_at, expire_at) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?)";

            try (Connection conn = databaseManager.getConnection();
                 PreparedStatement stmt = conn.prepareStatement(sql)) {

                stmt.setString(1, playerName);
                stmt.setString(2, type);
                stmt.setInt(3, newRemaining);
                stmt.setInt(4, newTotal);
                stmt.setString(5, granter);
                stmt.setLong(6, createdAt);
                stmt.setLong(7, expireAt);
                stmt.executeUpdate();

            } catch (SQLException e) {
                Map<String, String> ph = new HashMap<>();
                ph.put("error", e.getMessage());
                plugin.sendError(plugin.getLanguageManager().getMessage("claim.grant-save-failed", ph));
                return null;
            }

            ClaimGrant grant = new ClaimGrant(playerName, type, newRemaining, newTotal,
                    granter, createdAt, expireAt);
            grants.put(cacheKey, grant);
            return grant;
        }
    }

    public int revoke(String playerName, String type) {
        String sql = type == null
                ? "DELETE FROM claim_grants WHERE player_name = ? COLLATE NOCASE"
                : "DELETE FROM claim_grants WHERE player_name = ? COLLATE NOCASE AND grant_type = ?";

        int deleted = 0;
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            stmt.setString(1, playerName);
            if (type != null) {
                stmt.setString(2, type);
            }
            deleted = stmt.executeUpdate();

        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.grant-revoke-failed", ph));
            return 0;
        }

        if (type == null) {
            for (String t : allTypes()) {
                grants.remove(key(playerName, t));
            }
        } else {
            grants.remove(key(playerName, type));
        }
        return deleted;
    }

    public ClaimGrant getUsableGrant(String playerName, String type) {
        ClaimGrant grant = grants.get(key(playerName, type));
        if (grant == null) {
            return null;
        }
        if (!grant.isUsable()) {
            return null;
        }
        return grant;
    }

    public ClaimGrant getGrant(String playerName, String type) {
        return grants.get(key(playerName, type));
    }

    public List<ClaimGrant> getUsableGrants(String playerName) {
        List<ClaimGrant> list = new ArrayList<>();
        for (String type : allTypes()) {
            ClaimGrant grant = getUsableGrant(playerName, type);
            if (grant != null) {
                list.add(grant);
            }
        }
        return list;
    }

    public List<ClaimGrant> getAllUsableGrants() {
        List<ClaimGrant> list = new ArrayList<>();
        for (ClaimGrant grant : grants.values()) {
            if (grant.isUsable()) {
                list.add(grant);
            }
        }
        list.sort((a, b) -> Long.compare(a.getExpireAt(), b.getExpireAt()));
        return list;
    }

    public ConsumeResult tryConsume(String playerName, String type, long snapshotId, int slot) {
        ClaimGrant grant = grants.get(key(playerName, type));
        if (grant == null) {
            return ConsumeResult.NO_GRANT;
        }
        if (grant.isExpired()) {
            return ConsumeResult.EXPIRED;
        }

        Set<Integer> taken = takenCache.computeIfAbsent(
                takenKey(playerName, snapshotId), k -> new CopyOnWriteArraySet<>());

        synchronized (grant) {
            if (grant.getRemaining() <= 0) {
                return ConsumeResult.EXHAUSTED;
            }
            if (!taken.add(slot)) {
                return ConsumeResult.ALREADY_TAKEN;
            }
            grant.setRemaining(grant.getRemaining() - 1);
        }

        final int remainingAfter = grant.getRemaining();
        final long takenAt = now();

        // 先写已领取槽位（防重复靠它），再更新额度。关服时调度不了任务，退回同步写，扣减不能丢
        if (plugin.isEnabled()) {
            IScheduler.runAsync(plugin, new Runnable() {
                @Override
                public void run() {
                    persistTaken(playerName, snapshotId, slot, takenAt);
                    persistRemaining(playerName, type, remainingAfter);
                }
            });
        } else {
            persistTaken(playerName, snapshotId, slot, takenAt);
            persistRemaining(playerName, type, remainingAfter);
        }

        if (remainingAfter <= 0) {
            grants.remove(key(playerName, type));
        }

        return ConsumeResult.SUCCESS;
    }

    private void persistTaken(String playerName, long snapshotId, int slot, long takenAt) {
        String sql = "INSERT OR IGNORE INTO claim_taken (player_name, snapshot_id, slot, taken_at) " +
                "VALUES (?, ?, ?, ?)";
        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            stmt.setString(1, playerName);
            stmt.setLong(2, snapshotId);
            stmt.setInt(3, slot);
            stmt.setLong(4, takenAt);
            stmt.executeUpdate();

        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.taken-save-failed", ph));
        }
    }

    private void persistRemaining(String playerName, String type, int remaining) {
        String sql = remaining > 0
                ? "UPDATE claim_grants SET remaining = ? WHERE player_name = ? COLLATE NOCASE AND grant_type = ?"
                : "DELETE FROM claim_grants WHERE player_name = ? COLLATE NOCASE AND grant_type = ?";

        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            if (remaining > 0) {
                stmt.setInt(1, remaining);
                stmt.setString(2, playerName);
                stmt.setString(3, type);
            } else {
                stmt.setString(1, playerName);
                stmt.setString(2, type);
            }
            stmt.executeUpdate();

        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.grant-save-failed", ph));
        }
    }

    public Set<Integer> loadTakenSlots(String playerName, long snapshotId) {
        String cacheKey = takenKey(playerName, snapshotId);
        Set<Integer> cached = takenCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        Set<Integer> result = new CopyOnWriteArraySet<>();
        String sql = "SELECT slot FROM claim_taken WHERE player_name = ? COLLATE NOCASE AND snapshot_id = ?";

        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            stmt.setString(1, playerName);
            stmt.setLong(2, snapshotId);

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    result.add(rs.getInt("slot"));
                }
            }
        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.taken-load-failed", ph));
        }

        takenCache.put(cacheKey, result);
        return result;
    }

    public Map<Long, Integer> countTakenBySnapshot(String playerName) {
        Map<Long, Integer> result = new HashMap<>();
        String sql = "SELECT snapshot_id, COUNT(*) AS cnt FROM claim_taken " +
                "WHERE player_name = ? COLLATE NOCASE GROUP BY snapshot_id";

        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            stmt.setString(1, playerName);

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    result.put(rs.getLong("snapshot_id"), rs.getInt("cnt"));
                }
            }
        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.taken-load-failed", ph));
        }
        return result;
    }

    public List<SnapshotEntry> listSnapshots(String playerName, String type) {
        List<SnapshotEntry> list = new ArrayList<>();
        String sql = "SELECT id, player_name, created_at FROM inventory_snapshots " +
                "WHERE player_name = ? COLLATE NOCASE AND snapshot_type = ? ORDER BY created_at DESC, id DESC";

        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            stmt.setString(1, playerName);
            stmt.setString(2, type);

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    list.add(new SnapshotEntry(rs.getLong("id"), rs.getString("player_name"),
                            type, rs.getLong("created_at"), null));
                }
            }
        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.snapshot-query-failed", ph));
        }
        return list;
    }

    public SnapshotEntry getSnapshotById(long snapshotId) {
        String sql = "SELECT id, player_name, snapshot_type, created_at, snapshot_data " +
                "FROM inventory_snapshots WHERE id = ?";

        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            stmt.setLong(1, snapshotId);

            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return new SnapshotEntry(rs.getLong("id"), rs.getString("player_name"),
                            rs.getString("snapshot_type"), rs.getLong("created_at"),
                            rs.getString("snapshot_data"));
                }
            }
        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.snapshot-query-failed", ph));
        }
        return null;
    }

    // 全局索引：背包 0~44，末影箱 0~26，饰品栏为批次号 × 54 + 批内槽位，和保存时的分批规则对应。
    // 只由数据本身决定，不受清理、翻页影响，所以能拿来持久化「已领取」
    public LinkedHashMap<Integer, ItemStack> parseSnapshotItems(SnapshotEntry entry) {
        LinkedHashMap<Integer, ItemStack> result = new LinkedHashMap<>();
        if (entry == null || entry.getData() == null || entry.getData().isEmpty()) {
            return result;
        }

        try {
            String type = entry.getType();

            if (DataManager.TYPE_CURIOS.equals(type)) {
                // 饰品栏：可能为分批格式，也可能是旧版单批格式
                String[] batches = entry.getData().contains(SeekInventory.CURIOS_BATCH_SEPARATOR)
                        ? entry.getData().split("\\|\\|\\|")
                        : new String[]{entry.getData()};

                for (int batch = 0; batch < batches.length; batch++) {
                    String batchData = batches[batch];
                    if (batchData == null || batchData.isEmpty()) {
                        continue;
                    }
                    Inventory temp = Bukkit.createInventory(null, 54);
                    ISerializer.deserializerInventory(temp, batchData);

                    for (int i = 0; i < 54; i++) {
                        ItemStack item = temp.getItem(i);
                        if (!IItem.isEmpty(item)) {
                            result.put(batch * 54 + i, item);
                        }
                    }
                }
            } else {
                int size = DataManager.TYPE_INVENTORY.equals(type) ? 45 : 27;
                Inventory temp = Bukkit.createInventory(null, size);
                ISerializer.deserializerInventory(temp, entry.getData());

                for (int i = 0; i < size; i++) {
                    ItemStack item = temp.getItem(i);
                    if (!IItem.isEmpty(item)) {
                        result.put(i, item);
                    }
                }
            }
        } catch (Exception e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage() != null ? e.getMessage() : "Unknown");
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.snapshot-parse-failed", ph));
            return new LinkedHashMap<>();
        }

        return result;
    }

    public long insertLog(ClaimLog log) {
        String sql = "INSERT INTO claim_logs (player_name, grant_type, snapshot_id, snapshot_time, " +
                "item_summary, item_count, remaining_after, claimed_at, reported) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0)";

        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {

            stmt.setString(1, log.getPlayerName());
            stmt.setString(2, log.getGrantType());
            stmt.setLong(3, log.getSnapshotId());
            stmt.setLong(4, log.getSnapshotTime());
            stmt.setString(5, log.getItemSummary());
            stmt.setInt(6, log.getItemCount());
            stmt.setInt(7, log.getRemainingAfter());
            stmt.setLong(8, log.getClaimedAt());
            stmt.executeUpdate();

            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
            }
        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.log-save-failed", ph));
        }
        return -1L;
    }

    public List<ClaimLog> getUnreportedLogs() {
        List<ClaimLog> list = new ArrayList<>();
        String sql = "SELECT * FROM claim_logs WHERE reported = 0 ORDER BY claimed_at ASC LIMIT 200";

        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {

            while (rs.next()) {
                list.add(readLog(rs));
            }
        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.log-query-failed", ph));
        }
        return list;
    }

    public void markReported(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        String sql = "UPDATE claim_logs SET reported = 1 WHERE id = ?";

        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            for (Long id : ids) {
                if (id == null || id < 0) {
                    continue;
                }
                stmt.setLong(1, id);
                stmt.addBatch();
            }
            stmt.executeBatch();

        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.log-save-failed", ph));
        }
    }

    public List<ClaimLog> getLogs(String playerName, int page, int pageSize) {
        List<ClaimLog> list = new ArrayList<>();
        String sql = playerName == null
                ? "SELECT * FROM claim_logs ORDER BY claimed_at DESC LIMIT ? OFFSET ?"
                : "SELECT * FROM claim_logs WHERE player_name = ? COLLATE NOCASE ORDER BY claimed_at DESC LIMIT ? OFFSET ?";

        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            int idx = 1;
            if (playerName != null) {
                stmt.setString(idx++, playerName);
            }
            stmt.setInt(idx++, pageSize);
            stmt.setInt(idx, Math.max(0, (page - 1) * pageSize));

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    list.add(readLog(rs));
                }
            }
        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.log-query-failed", ph));
        }
        return list;
    }

    public int countLogs(String playerName) {
        String sql = playerName == null
                ? "SELECT COUNT(*) FROM claim_logs"
                : "SELECT COUNT(*) FROM claim_logs WHERE player_name = ? COLLATE NOCASE";

        try (Connection conn = databaseManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            if (playerName != null) {
                stmt.setString(1, playerName);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getInt(1);
                }
            }
        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.log-query-failed", ph));
        }
        return 0;
    }

    private ClaimLog readLog(ResultSet rs) throws SQLException {
        return new ClaimLog(
                rs.getLong("id"),
                rs.getString("player_name"),
                rs.getString("grant_type"),
                rs.getLong("snapshot_id"),
                rs.getLong("snapshot_time"),
                rs.getString("item_summary"),
                rs.getInt("item_count"),
                rs.getInt("remaining_after"),
                rs.getLong("claimed_at"));
    }

    public void cleanup() {
        long current = now();
        int keepDays = plugin.getConfigManager().getClaimLogKeepDays();
        long logCutoff = current - (long) keepDays * 24L * 3600L;

        try (Connection conn = databaseManager.getConnection()) {

            try (PreparedStatement stmt = conn.prepareStatement(
                    "DELETE FROM claim_grants WHERE expire_at <= ? OR remaining <= 0")) {
                stmt.setLong(1, current);
                stmt.executeUpdate();
            }

            try (PreparedStatement stmt = conn.prepareStatement(
                    "DELETE FROM claim_logs WHERE reported = 1 AND claimed_at < ?")) {
                stmt.setLong(1, logCutoff);
                stmt.executeUpdate();
            }

            try (Statement stmt = conn.createStatement()) {
                stmt.executeUpdate("DELETE FROM claim_taken WHERE snapshot_id NOT IN " +
                        "(SELECT id FROM inventory_snapshots)");
            }

        } catch (SQLException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("claim.cleanup-failed", ph));
        }

        grants.entrySet().removeIf(entry -> !entry.getValue().isUsable());
        if (takenCache.size() > 512) {
            // 已领取槽位缓存仅为读取加速，超过阈值直接整体丢弃，下次访问按需重建
            takenCache.clear();
        }
    }

    private String key(String playerName, String type) {
        return playerName.toLowerCase(Locale.ROOT) + "|" + type;
    }

    private String takenKey(String playerName, long snapshotId) {
        return playerName.toLowerCase(Locale.ROOT) + "|" + snapshotId;
    }

    private long now() {
        return System.currentTimeMillis() / 1000L;
    }

    public static List<String> allTypes() {
        return Collections.unmodifiableList(java.util.Arrays.asList(
                DataManager.TYPE_INVENTORY, DataManager.TYPE_ENDERCHEST, DataManager.TYPE_CURIOS));
    }
}
