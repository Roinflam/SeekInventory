package com.flameforge.seekinventory;

import com.flameforge.seekinventory.claim.ClaimManager;
import com.flameforge.seekinventory.claim.ClaimReporter;
import com.flameforge.seekinventory.command.ClaimCommands;
import com.flameforge.seekinventory.command.ClaimTabComplete;
import com.flameforge.seekinventory.command.SeekTabComplete;
import com.flameforge.seekinventory.curios.CuriosHandler;
import com.flameforge.seekinventory.curios.CuriosSupport;
import com.flameforge.seekinventory.gui.ClaimInterface;
import com.flameforge.seekinventory.gui.ClaimMenuInterface;
import com.flameforge.seekinventory.gui.OfflineEndInterface;
import com.flameforge.seekinventory.gui.OfflineInterface;
import com.flameforge.seekinventory.gui.OnlineCuriosInterface;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bstats.bukkit.Metrics;
import com.flameforge.seekinventory.command.Commands;
import com.flameforge.seekinventory.command.Inv;
import com.flameforge.seekinventory.command.InvTabComplete;
import com.flameforge.seekinventory.config.ConfigManager;
import com.flameforge.seekinventory.config.DataManager;
import com.flameforge.seekinventory.config.LanguageManager;
import com.flameforge.seekinventory.listenevent.Events;
import com.flameforge.seekinventory.util.PlayerDataFiles;
import pers.tany.yukinoaapi.interfacepart.other.IString;
import pers.tany.yukinoaapi.interfacepart.register.IRegister;
import pers.tany.yukinoaapi.interfacepart.scheduler.IScheduler;
import pers.tany.yukinoaapi.interfacepart.serializer.ISerializer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * @author Tany天炎
 */
public class SeekInventory extends JavaPlugin {

    private static SeekInventory instance;

    private ConfigManager configManager;

    private LanguageManager languageManager;

    private DataManager dataManager;

    private ClaimManager claimManager;

    private ClaimReporter claimReporter;

    private IScheduler.Task autoSaveTask;

    private IScheduler.Task cleanupTask;

    private Metrics metrics;

    private static final int BSTATS_PLUGIN_ID = 29016;

    public static final String CURIOS_BATCH_SEPARATOR = "|||";

    private static final int CAPTURE_MAX_PLAYERS_PER_TICK = 3;

    // 用完就留到下一 tick，但每 tick 至少采一名，保证有进展
    private static final long CAPTURE_BUDGET_NANOS = 2_000_000L;

    private static final long WRITER_SHUTDOWN_WAIT_SECONDS = 60L;

    // 中途才上线的玩家不进这一轮
    private final Deque<UUID> pendingCapture = new ArrayDeque<>();

    private List<CapturedSnapshot> roundSnapshots;

    private IScheduler.Task roundTask;

    private long roundStartTime;

    // Folia 上没有能一次读完所有玩家背包的线程：每名玩家在自己的线程里采，全部采完（或下线）后一起交给写库线程
    private final AtomicReference<FoliaRound> foliaRound = new AtomicReference<>();

    private static final class FoliaRound {
        private final Set<UUID> pending = ConcurrentHashMap.newKeySet();
        private final Queue<CapturedSnapshot> captured = new ConcurrentLinkedQueue<>();
        private final AtomicInteger remaining = new AtomicInteger();
        private final AtomicBoolean finished = new AtomicBoolean();
        private final long startTime = System.currentTimeMillis();
    }

    // 自动保存和手动保存都排在这里按先后写；卸载时要等它写完再关连接池
    private ExecutorService snapshotWriter;

    // 只存序列化好的字符串，写库线程不能再碰 Player、Inventory、Curios capability 或 NMS 对象
    private static final class CapturedSnapshot {

        private final String playerName;

        private final String inventoryData;

        private final String enderChestData;

        private final String curiosData;

        private final boolean curiosExpected;

        private CapturedSnapshot(String playerName, String inventoryData, String enderChestData,
                                 String curiosData, boolean curiosExpected) {
            this.playerName = playerName;
            this.inventoryData = inventoryData;
            this.enderChestData = enderChestData;
            this.curiosData = curiosData;
            this.curiosExpected = curiosExpected;
        }
    }

    @Override
    public void onEnable() {
        instance = this;

        languageManager = new LanguageManager(this);
        languageManager.loadLanguage();

        if (!hasScheduler()) {
            sendMessage(languageManager.getMessage("plugin.scheduler-missing"));
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        configManager = new ConfigManager(this);
        configManager.loadConfig();

        PlayerDataFiles.init();
        sendMessage(languageManager.getMessage("console.player-data-folder", "folder", PlayerDataFiles.folder().getPath()));
        int staleFiles = PlayerDataFiles.countStaleLegacyFiles();
        if (staleFiles > 0) {
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("folder", PlayerDataFiles.legacyFolder().getPath());
            placeholders.put("count", String.valueOf(staleFiles));
            sendWarning(languageManager.getMessage("console.stale-legacy-player-data", placeholders));
        }

        dataManager = new DataManager(this);
        dataManager.initialize();
        snapshotWriter = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "SeekInventory-SnapshotWriter");
            t.setDaemon(true);
            return t;
        });

        claimManager = new ClaimManager(this);
        claimManager.initialize();
        claimReporter = new ClaimReporter(this);
        claimReporter.registerListener();

        Commands commands = new Commands(this);
        Inv invCommand = new Inv(this);
        ClaimCommands claimCommands = new ClaimCommands(this);

        SeekTabComplete seekTabComplete = new SeekTabComplete(this);
        InvTabComplete invTabComplete = new InvTabComplete(this);
        ClaimTabComplete claimTabComplete = new ClaimTabComplete(this);

        IRegister.registerCommands(this, "SeekInventory", commands);
        IRegister.registerCommands(this, "Inv", invCommand);
        IRegister.registerCommands(this, "SeekClaim", claimCommands);

        if (this.getCommand("SeekInventory") != null) {
            this.getCommand("SeekInventory").setTabCompleter(seekTabComplete);
        }
        if (this.getCommand("Inv") != null) {
            this.getCommand("Inv").setTabCompleter(invTabComplete);
        }
        if (this.getCommand("SeekClaim") != null) {
            this.getCommand("SeekClaim").setTabCompleter(claimTabComplete);
        }

        IRegister.registerEvents(this, new Events(this));
        IRegister.registerEvents(this, new RoundQuitListener());

        startAutoSaveTask();

        startCleanupTask();

        metrics = new Metrics(this, BSTATS_PLUGIN_ID);

        // 启动时就验证反射处理器，免得到第一次备份才发现失效
        if (CuriosSupport.isAvailable()) {
            if (CuriosHandler.isInitialized()) {
                sendMessage(languageManager.getMessage("console.curios-detected"));
            } else {
                sendWarning(languageManager.getMessage("console.curios-handler-init-failed"));
            }
        }

        sendMessage(languageManager.getMessage("plugin.enabled"));
    }

    @Override
    public void onDisable() {
        stopAutoSaveTask();

        // 进行中的一轮：剩下的玩家在这里同步采完，交给写库线程并等它写完再关连接池，免得排在后面的玩家没有快照
        finishRoundNow();
        shutdownSnapshotWriter();

        stopCleanupTask();

        OfflineInterface.saveAndCloseAll();
        OfflineEndInterface.saveAndCloseAll();
        OfflineInterface.cleanup();
        OfflineEndInterface.cleanup();

        // 领取界面也要清，不然热重载后监听器会重复注册
        ClaimInterface.cleanup();
        ClaimMenuInterface.cleanup();
        OnlineCuriosInterface.cleanup();

        if (dataManager != null) {
            dataManager.close();
        }

        if (languageManager != null) {
            sendMessage(languageManager.getMessage("plugin.disabled"));
        }
    }

    private void startAutoSaveTask() {
        if (!configManager.isAutoSave()) {
            sendMessage(languageManager.getMessage("console.auto-save-disabled"));
            return;
        }

        int intervalTicks = configManager.getSaveInterval() * 60 * 20;

        // 必须在主线程跑：采集要读 Player、Inventory 和 Curios capability。写库交给写库线程，不卡主线程
        autoSaveTask = IScheduler.runGlobalTimer(this, task -> saveAllSnapshots(), intervalTicks, intervalTicks);

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("interval", String.valueOf(configManager.getSaveInterval()));
        sendMessage(languageManager.getMessage("console.auto-save-started", placeholders));
    }

    private void stopAutoSaveTask() {
        if (autoSaveTask != null) {
            autoSaveTask.cancel();
            autoSaveTask = null;
        }
    }

    private void startCleanupTask() {
        cleanupTask = IScheduler.runAsyncTimer(this, task -> {
            dataManager.cleanAllOldSnapshots();

            int autoCleanDays = configManager.getAutoCleanDays();
            dataManager.cleanExpiredSnapshots(autoCleanDays);

            if (claimManager != null) {
                claimManager.cleanup();
            }
        // 每小时一次。首次推迟 5 分钟（6000 tick），和同样从启动算起、默认 30 分钟一次的自动保存错开，
        // 不然每隔一次保存就和清理在同一 tick 开始，清理删库时保存要等锁
        }, 72000 + 6000, 72000);
    }

    private void stopCleanupTask() {
        if (cleanupTask != null) {
            cleanupTask.cancel();
            cleanupTask = null;
        }
    }

    public void saveAllSnapshots() {
        if (IScheduler.isFolia()) {
            startFoliaRound();
            return;
        }
        if (!Bukkit.isPrimaryThread()) {
            IScheduler.runGlobal(this, this::saveAllSnapshots);
            return;
        }

        if (roundTask != null) {
            getLogger().warning("上一轮自动保存还没采集完（剩 " + pendingCapture.size() + " 名玩家），本次跳过");
            return;
        }

        List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        if (players.isEmpty()) {
            return;
        }

        pendingCapture.clear();
        for (Player player : players) {
            if (player != null) {
                pendingCapture.add(player.getUniqueId());
            }
        }
        roundSnapshots = new ArrayList<>(pendingCapture.size());
        roundStartTime = System.currentTimeMillis();

        roundTask = IScheduler.runGlobalTimer(this, task -> captureRoundBatch(), 1L, 1L);
        captureRoundBatch();
    }

    private void captureRoundBatch() {
        if (roundTask == null) {
            return;
        }
        long start = System.nanoTime();
        int captured = 0;
        while (!pendingCapture.isEmpty()) {
            if (captured >= CAPTURE_MAX_PLAYERS_PER_TICK
                    || (captured > 0 && System.nanoTime() - start >= CAPTURE_BUDGET_NANOS)) {
                return;
            }
            Player player = Bukkit.getPlayer(pendingCapture.poll());
            if (player == null || !player.isOnline()) {
                // 已下线：下线事件里已经采过了
                continue;
            }
            captureIntoRound(player);
            captured++;
        }
        finishRound();
    }

    // 同一名玩家的背包、末影箱、饰品要在同一 tick 里采完，拆开的话两次采集之间挪动的物品会两边都有或都没有
    private void captureIntoRound(Player player) {
        try {
            roundSnapshots.add(capturePlayerSnapshot(player));
        } catch (Exception e) {
            logCaptureFailure(player, e);
        }
    }

    private void logCaptureFailure(Player player, Exception e) {
        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("player", player.getName());
        placeholders.put("error", getErrorMessage(e));
        sendError(languageManager.getMessage("snapshot.save-player-failed", placeholders));
    }

    private void startFoliaRound() {
        FoliaRound old = foliaRound.get();
        if (old != null) {
            // 正常几秒就采完；卡了五分钟多半是哪个玩家的任务没回来，先把已采到的写掉再开新一轮
            if (System.currentTimeMillis() - old.startTime < 300_000L) {
                getLogger().warning("上一轮自动保存还没采集完（剩 " + old.pending.size() + " 名玩家），本次跳过");
                return;
            }
            finishFoliaRound(old);
        }

        List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        if (players.isEmpty()) {
            return;
        }
        final FoliaRound round = new FoliaRound();
        for (Player player : players) {
            round.pending.add(player.getUniqueId());
        }
        round.remaining.set(players.size());
        if (!foliaRound.compareAndSet(old, round)) {
            return;
        }

        for (final Player player : players) {
            Runnable done = () -> {
                if (round.remaining.decrementAndGet() <= 0) {
                    finishFoliaRound(round);
                }
            };
            // retired：玩家在任务执行前下线，下线事件里已经采过了，这里只计数
            IScheduler.runAtEntityLater(this, player, () -> {
                if (round.pending.remove(player.getUniqueId())) {
                    captureIntoFoliaRound(round, player, false);
                }
                done.run();
            }, done, 1L);
        }
    }

    private void captureIntoFoliaRound(FoliaRound round, Player player, boolean anyThread) {
        try {
            round.captured.add(capturePlayerSnapshot(player, anyThread));
        } catch (Exception e) {
            logCaptureFailure(player, e);
        }
    }

    private void finishFoliaRound(FoliaRound round) {
        if (!round.finished.compareAndSet(false, true)) {
            return;
        }
        foliaRound.compareAndSet(round, null);
        round.pending.clear();
        writeRound(new ArrayList<>(round.captured), round.startTime);
    }

    // LOWEST：赶在别的插件处理下线（清背包、转移物品之类）之前采，最接近这一轮开始时的样子
    private final class RoundQuitListener implements Listener {
        @EventHandler(priority = EventPriority.LOWEST)
        public void onPlayerQuit(PlayerQuitEvent evt) {
            FoliaRound round = foliaRound.get();
            if (round != null) {
                Player player = evt.getPlayer();
                if (round.pending.remove(player.getUniqueId())) {
                    captureIntoFoliaRound(round, player, false);
                }
                return;
            }
            if (roundTask == null) {
                return;
            }
            Player player = evt.getPlayer();
            if (pendingCapture.remove(player.getUniqueId())) {
                captureIntoRound(player);
            }
        }
    }

    private void finishRoundNow() {
        FoliaRound round = foliaRound.get();
        if (round != null) {
            // 卸载时各区域线程已经停了，剩下的玩家直接在这里读
            for (UUID uuid : new ArrayList<>(round.pending)) {
                Player player = Bukkit.getPlayer(uuid);
                if (round.pending.remove(uuid) && player != null && player.isOnline()) {
                    captureIntoFoliaRound(round, player, true);
                }
            }
            finishFoliaRound(round);
            return;
        }
        if (roundTask == null) {
            return;
        }
        while (!pendingCapture.isEmpty()) {
            Player player = Bukkit.getPlayer(pendingCapture.poll());
            if (player != null && player.isOnline()) {
                captureIntoRound(player);
            }
        }
        finishRound();
    }

    private void finishRound() {
        if (roundTask != null) {
            roundTask.cancel();
            roundTask = null;
        }
        final List<CapturedSnapshot> capturedSnapshots = roundSnapshots;
        final long totalStartTime = roundStartTime;
        roundSnapshots = null;
        pendingCapture.clear();

        writeRound(capturedSnapshots, totalStartTime);
    }

    private void writeRound(final List<CapturedSnapshot> capturedSnapshots, final long totalStartTime) {
        if (capturedSnapshots == null || capturedSnapshots.isEmpty()) {
            return;
        }

        // 按顺序逐个写，每位玩家各开一个数据库任务的话连接池会瞬间并发过高
        submitWrite(() -> {
            int successCount = 0;

            for (CapturedSnapshot snapshot : capturedSnapshots) {
                if (persistCapturedSnapshot(snapshot)) {
                    successCount++;
                }
            }

            long totalElapsed = System.currentTimeMillis() - totalStartTime;

            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("count", String.valueOf(successCount));
            placeholders.put("time", String.valueOf(totalElapsed));
            sendMessage(languageManager.getMessage("snapshot.batch-save-complete", placeholders));

            // 广播必须回主线程；卸载中就不广播了
            if (isEnabled()) {
                try {
                    IScheduler.runGlobal(SeekInventory.this, () -> {
                        String message = languageManager.getMessage("snapshot.auto-save-complete");
                        Bukkit.broadcastMessage(IString.color(message));
                    });
                } catch (RuntimeException ignored) {
                    // 卸载过程中排不上任务
                }
            }
        });
    }

    private void submitWrite(Runnable task) {
        ExecutorService writer = snapshotWriter;
        if (writer != null) {
            try {
                writer.execute(task);
                return;
            } catch (RejectedExecutionException ignored) {
                // 已关闭，落到下面同步写
            }
        }
        task.run();
    }

    // 必须在关闭连接池之前调用
    private void shutdownSnapshotWriter() {
        ExecutorService writer = snapshotWriter;
        snapshotWriter = null;
        if (writer == null) {
            return;
        }
        writer.shutdown();
        try {
            if (!writer.awaitTermination(WRITER_SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS)) {
                getLogger().severe("快照写库线程 " + WRITER_SHUTDOWN_WAIT_SECONDS + " 秒内没有写完，剩下的快照没有保存");
                writer.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private CapturedSnapshot capturePlayerSnapshot(Player player) {
        return capturePlayerSnapshot(player, false);
    }

    private CapturedSnapshot capturePlayerSnapshot(Player player, boolean anyThread) {
        if (!anyThread && (player == null ? !Bukkit.isPrimaryThread() : !IScheduler.isOwnedByCurrentRegion(player))) {
            throw new IllegalStateException("玩家快照只能在服务器主线程采集");
        }
        if (player == null || !player.isOnline()) {
            throw new IllegalStateException("玩家已离线，无法采集快照");
        }

        Inventory invTemp = Bukkit.createInventory(null, 45);
        Inventory endTemp = Bukkit.createInventory(null, 27);

        for (int i = 0; i < 41; i++) {
            ItemStack itemStack = null;
            if (i == 36) {
                itemStack = player.getInventory().getItem(39);
            } else if (i == 37) {
                itemStack = player.getInventory().getItem(38);
            } else if (i == 38) {
                itemStack = player.getInventory().getItem(37);
            } else if (i == 39) {
                itemStack = player.getInventory().getItem(36);
            } else if (i < player.getInventory().getSize()) {
                // 1.8 及以下没有副手，背包只有 40 格
                try {
                    itemStack = player.getInventory().getItem(i);
                } catch (Exception e) {
                    getLogger().warning("读取玩家 " + player.getName() + " 背包槽位 " + i
                            + " 失败，已按空槽处理: " + getErrorMessage(e));
                }
            }
            invTemp.setItem(i, itemStack);
        }

        for (int i = 0; i < 27; i++) {
            endTemp.setItem(i, player.getEnderChest().getItem(i));
        }

        String invData = ISerializer.serializerInventory(invTemp);
        String endData = ISerializer.serializerInventory(endTemp);

        boolean curiosExpected = CuriosSupport.isAvailable();
        String curiosData = null;

        if (curiosExpected) {
            try {
                List<ItemStack> curiosItems = CuriosHandler.getCuriosItems(player);
                // 饰品栏合法为空也要存一条空快照，不然「最新记录」会停在旧饰品
                curiosData = serializeCuriosItems(curiosItems);
            } catch (Exception e) {
                Map<String, String> placeholders = new HashMap<>();
                placeholders.put("player", player.getName());
                placeholders.put("error", getErrorMessage(e));
                sendWarning(languageManager.getMessage("snapshot.curios-save-failed", placeholders));
            }
        }

        return new CapturedSnapshot(player.getName(), invData, endData, curiosData, curiosExpected);
    }

    private String serializeCuriosItems(List<ItemStack> curiosItems) {
        if (curiosItems == null || curiosItems.isEmpty()) {
            // 读取端固定用 54 格容器反序列化 Curios，空快照也保持 54 格
            Inventory emptyCurios = Bukkit.createInventory(null, 54);
            return ISerializer.serializerInventory(emptyCurios);
        }

        StringBuilder curiosDataBuilder = new StringBuilder();
        int totalItems = curiosItems.size();
        int batchCount = (totalItems + 53) / 54;

        for (int batch = 0; batch < batchCount; batch++) {
            int batchStart = batch * 54;
            int batchEnd = Math.min(batchStart + 54, totalItems);
            int batchSize = batchEnd - batchStart;

            int invSize = calculateInventorySize(batchSize);
            Inventory curiosTemp = Bukkit.createInventory(null, invSize);

            for (int i = 0; i < batchSize; i++) {
                ItemStack item = curiosItems.get(batchStart + i);
                curiosTemp.setItem(i, item == null ? null : item.clone());
            }

            if (batch > 0) {
                curiosDataBuilder.append(CURIOS_BATCH_SEPARATOR);
            }
            curiosDataBuilder.append(ISerializer.serializerInventory(curiosTemp));
        }

        return curiosDataBuilder.toString();
    }

    private boolean persistCapturedSnapshot(CapturedSnapshot snapshot) {
        long startTime = System.currentTimeMillis();

        boolean inventorySaved = dataManager.saveSnapshot(
                snapshot.playerName, DataManager.TYPE_INVENTORY, snapshot.inventoryData);
        boolean enderChestSaved = dataManager.saveSnapshot(
                snapshot.playerName, DataManager.TYPE_ENDERCHEST, snapshot.enderChestData);

        boolean curiosSaved = true;
        if (snapshot.curiosExpected) {
            // null 是读 Curios 时真出了故障，不能拿空快照盖过去
            curiosSaved = snapshot.curiosData != null
                    && dataManager.saveSnapshot(snapshot.playerName, DataManager.TYPE_CURIOS, snapshot.curiosData);
        }

        boolean success = inventorySaved && enderChestSaved && curiosSaved;
        if (success) {
            long elapsed = System.currentTimeMillis() - startTime;
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("player", snapshot.playerName);
            placeholders.put("time", String.valueOf(elapsed));
            sendMessage(languageManager.getMessage("snapshot.save-player-success", placeholders));
        }

        return success;
    }

    private int calculateInventorySize(int itemCount) {
        if (itemCount <= 0) {
            return 9;
        }
        int size = ((itemCount + 8) / 9) * 9;
        return Math.min(54, Math.max(9, size));
    }

    public void savePlayerSnapshot(final Player player) {
        if (player == null ? !Bukkit.isPrimaryThread() : !IScheduler.isOwnedByCurrentRegion(player)) {
            if (player == null) {
                IScheduler.runGlobal(this, () -> savePlayerSnapshot(null));
            } else {
                IScheduler.runAtEntity(this, player, () -> savePlayerSnapshot(player));
            }
            return;
        }

        final CapturedSnapshot snapshot;
        try {
            snapshot = capturePlayerSnapshot(player);
        } catch (Exception e) {
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("player", player == null ? "Unknown" : player.getName());
            placeholders.put("error", getErrorMessage(e));
            sendError(languageManager.getMessage("snapshot.save-player-failed", placeholders));
            return;
        }

        submitWrite(() -> persistCapturedSnapshot(snapshot));
    }

    private static boolean hasScheduler() {
        try {
            Class.forName("pers.tany.yukinoaapi.interfacepart.scheduler.IScheduler");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    private String getErrorMessage(Throwable throwable) {
        if (throwable == null) {
            return "Unknown";
        }
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        if (message == null || message.isEmpty()) {
            return current.getClass().getName();
        }
        return current.getClass().getName() + ": " + message;
    }

    public void sendMessage(String message) {
        Bukkit.getConsoleSender().sendMessage(message);
    }

    public void sendWarning(String message) {
        if (languageManager != null) {
            String prefix = languageManager.getMessage("console.warning-prefix");
            Bukkit.getConsoleSender().sendMessage(prefix + message);
        } else {
            Bukkit.getConsoleSender().sendMessage("§e[WARNING] " + message);
        }
    }

    public void sendError(String message) {
        if (languageManager != null) {
            String prefix = languageManager.getMessage("console.error-prefix");
            Bukkit.getConsoleSender().sendMessage(prefix + message);
        } else {
            Bukkit.getConsoleSender().sendMessage("§c[ERROR] " + message);
        }
    }

    public static SeekInventory getInstance() {
        return instance;
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public LanguageManager getLanguageManager() {
        return languageManager;
    }

    public DataManager getDataManager() {
        return dataManager;
    }

    public ClaimManager getClaimManager() {
        return claimManager;
    }

    public ClaimReporter getClaimReporter() {
        return claimReporter;
    }
}
