package com.flameforge.seekinventory.gui;

import com.flameforge.seekinventory.SeekInventory;
import com.flameforge.seekinventory.util.PlayerDataFiles;
import de.tr7zw.nbtapi.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import pers.tany.yukinoaapi.interfacepart.scheduler.IScheduler;
import pers.tany.yukinoaapi.interfacepart.item.IItem;
import pers.tany.yukinoaapi.interfacepart.other.IRandom;
import pers.tany.yukinoaapi.interfacepart.other.IString;
import pers.tany.yukinoaapi.realizationpart.builder.ItemBuilder;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author Tany天炎
 */
public class OfflineEndInterface implements InventoryHolder {

    private static final Map<UUID, OfflineEndInterface> ACTIVE_GUIS = new ConcurrentHashMap<>();

    private static boolean registered = false;

    public static ConcurrentHashMap<String, ConcurrentHashMap<Integer, ItemStack>> offlineEndInv = new ConcurrentHashMap<>();

    private final SeekInventory plugin;

    private final String serial;

    private final Inventory inventory;

    private final Player viewer;

    private final OfflinePlayer offlinePlayer;

    private final File playerData;

    // 有物品读不出来时整份只读，关界面也不写回，免得把读不出的和没读到的物品一起覆盖掉
    private boolean loadFailed = false;

    private String readOnlyKey = "offline.read-only-view";

    // 同一名玩家已有别人开着离线末影箱时只读，两份各自整份写回会互相覆盖、多出物品
    private boolean viewOnly = false;

    public static void registerListener(Plugin plugin) {
        if (!registered) {
            Bukkit.getPluginManager().registerEvents(new GUIListener(), plugin);
            registered = true;
        }
    }

    public static void cleanup() {
        ACTIVE_GUIS.clear();
        registered = false;
    }

    // 插件停用时监听器随之注销，之后关界面不会再触发保存，所以先把还开着的界面写回再关掉
    public static void saveAndCloseAll() {
        for (UUID uuid : new ArrayList<>(ACTIVE_GUIS.keySet())) {
            OfflineEndInterface gui = ACTIVE_GUIS.remove(uuid);
            if (gui == null || gui.viewer.getOpenInventory().getTopInventory().getHolder() != gui) {
                continue;
            }
            if (!gui.loadFailed && !gui.viewOnly) {
                gui.saveEnderChestData();
            }
            gui.viewer.closeInventory();
        }
    }

    public OfflineEndInterface(Player viewer, OfflinePlayer offlinePlayer, SeekInventory plugin) {
        this.plugin = plugin;
        this.viewer = viewer;
        this.offlinePlayer = offlinePlayer;
        this.serial = IRandom.createRandomString(8);

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("player", offlinePlayer.getName());
        String title = plugin.getLanguageManager().getMessage("gui.offline-enderchest-title", placeholders);

        this.inventory = Bukkit.createInventory(this, 27, IString.color(title));

        playerData = PlayerDataFiles.file(offlinePlayer.getUniqueId());

        // 服务端那边上一个离线界面没关就又开了新的：旧界面关闭时序号对不上不会写回，拿走的物品会多出一份，所以先写回再读
        OfflineEndInterface previous = ACTIVE_GUIS.get(viewer.getUniqueId());
        if (previous != null && !previous.loadFailed && !previous.viewOnly
                && viewer.getOpenInventory().getTopInventory().getHolder() == previous) {
            previous.saveEnderChestData();
        }
        if (previous != null) {
            ACTIVE_GUIS.remove(viewer.getUniqueId(), previous);
        }

        loadEnderChestData();

        for (OfflineEndInterface other : ACTIVE_GUIS.values()) {
            if (!other.viewer.getUniqueId().equals(viewer.getUniqueId())
                    && other.offlinePlayer.getUniqueId().equals(offlinePlayer.getUniqueId())) {
                viewOnly = true;
                break;
            }
        }

        registerListener(plugin);
        ACTIVE_GUIS.put(viewer.getUniqueId(), this);
    }

    // 界面下一 tick 才真正打开。这期间查看者下线、目标又上线、或打开被别的插件取消，都要撤掉登记，否则目标会一直被拦在服外
    public void open() {
        IScheduler.runAtEntity(plugin, viewer, () -> {
            OfflineEndInterface self = OfflineEndInterface.this;
            UUID viewerId = viewer.getUniqueId();
            if (ACTIVE_GUIS.get(viewerId) != self) {
                return;
            }
            if (!viewer.isOnline()) {
                ACTIVE_GUIS.remove(viewerId, self);
                return;
            }
            Player online = onlineTarget();
            if (online != null) {
                ACTIVE_GUIS.remove(viewerId, self);
                viewer.openInventory(new OnlineEndInterface(viewer, online, plugin).getInventory());
                return;
            }
            viewer.openInventory(inventory);
            if (viewer.getOpenInventory().getTopInventory().getHolder() != self) {
                ACTIVE_GUIS.remove(viewerId, self);
            }
        });
    }

    private Player onlineTarget() {
        String name = offlinePlayer.getName();
        return name == null ? null : Bukkit.getPlayerExact(name);
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    private void loadEnderChestData() {
        if (offlineEndInv.containsKey(offlinePlayer.getName())) {
            ConcurrentHashMap<Integer, ItemStack> cachedData = offlineEndInv.get(offlinePlayer.getName());
            for (int index : cachedData.keySet()) {
                inventory.setItem(index, cachedData.get(index));
            }
            return;
        }

        if (!playerData.isFile()) {
            loadFailed = true;
            readOnlyKey = "offline.no-data-file";
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("player", offlinePlayer.getName());
            placeholders.put("file", playerData.getPath());
            String message = plugin.getLanguageManager().getMessage("offline.no-data-file", placeholders);
            plugin.sendWarning(message);
            viewer.sendMessage(IString.color(message));
            return;
        }

        try {
            NBTFile nbtFile = new NBTFile(playerData);
            if (PlayerDataFiles.isOutdated(nbtFile)) {
                loadFailed = true;
                readOnlyKey = "offline.outdated-read-only";
                viewer.sendMessage(IString.color(plugin.getLanguageManager().getMessage(readOnlyKey, "player", offlinePlayer.getName())));
            }

            for (NBTCompound nbtCompound : nbtFile.getCompoundList("EnderItems")) {
                int index = nbtCompound.getInteger("Slot");
                ItemStack itemStack = NBTItem.convertNBTtoItem(nbtCompound);
                // 卸掉的模组物品在新版 NBT-API 里读出来是空气，不当成读取失败的话关界面写回时就被删了
                if (IItem.isEmpty(itemStack)) {
                    throw new IllegalStateException("slot " + nbtCompound.getInteger("Slot") + " unreadable");
                }
                inventory.setItem(index, itemStack);
            }
        } catch (Exception e) {
            loadFailed = true;
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("player", offlinePlayer.getName());
            placeholders.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("offline.load-enderchest-failed", placeholders));
            e.printStackTrace();
        }
    }

    private void handleClick(InventoryClickEvent evt) {
        if (loadFailed) {
            evt.setCancelled(true);
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("player", offlinePlayer.getName());
            placeholders.put("file", playerData.getPath());
            viewer.sendMessage(IString.color(plugin.getLanguageManager().getMessage(readOnlyKey, placeholders)));
            return;
        }
        if (viewOnly) {
            evt.setCancelled(true);
            viewer.sendMessage(IString.color(plugin.getLanguageManager().getMessage("offline.in-use-read-only")));
            return;
        }

        if (!viewer.hasPermission("si.edit")) {
            evt.setCancelled(true);
            viewer.sendMessage(IString.color(plugin.getLanguageManager().getMessage("gui.no-edit-permission")));
        }
    }

    private void handleClose(InventoryCloseEvent evt) {
        if (!loadFailed && !viewOnly) {
            saveEnderChestData();
        }
    }

    private void saveEnderChestData() {
        // 目标已经在线时写回的 .dat 会被他下线时的保存盖掉，拿走的物品反而多出一份
        if (onlineTarget() != null) {
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("player", offlinePlayer.getName());
            String message = plugin.getLanguageManager().getMessage("offline.target-online-not-saved", placeholders);
            plugin.sendWarning(message);
            if (viewer.isOnline()) {
                viewer.sendMessage(IString.color(message));
            }
            return;
        }
        try {
            PlayerDataFiles.edit(playerData, nbtFile -> {
                NBTCompoundList nbtListCompounds = nbtFile.getCompoundList("EnderItems");
                nbtListCompounds.clear();

                for (int i = 0; i < 27; i++) {
                    ItemStack itemStack = inventory.getItem(i);
                    if (!IItem.isEmpty(itemStack)) {
                        NBTCompound nbtCompound = new NBTContainer(IItem.getItemNBT(itemStack));
                        nbtCompound.setInteger("Slot", i);
                        nbtListCompounds.addCompound(nbtCompound);
                    }
                }
                return true;
            });
            offlineEndInv.remove(offlinePlayer.getName());

            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("player", offlinePlayer.getName());
            plugin.sendMessage(plugin.getLanguageManager().getMessage("offline.save-enderchest-success", placeholders));

        } catch (Exception e) {
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("player", offlinePlayer.getName());
            placeholders.put("error", e.getMessage());
            plugin.sendWarning(plugin.getLanguageManager().getMessage("offline.save-enderchest-failed", placeholders));

            ConcurrentHashMap<Integer, ItemStack> cachedData = new ConcurrentHashMap<>();
            for (int i = 0; i < 27; i++) {
                ItemStack item = inventory.getItem(i);
                cachedData.put(i, item == null ? new ItemBuilder(Material.AIR).getItemStack() : item);
            }
            offlineEndInv.put(offlinePlayer.getName(), cachedData);
        }
    }

    public String getSerial() {
        return serial;
    }

    public static boolean isEditing(UUID target) {
        for (OfflineEndInterface gui : ACTIVE_GUIS.values()) {
            if (gui.offlinePlayer.getUniqueId().equals(target)) {
                return true;
            }
        }
        return false;
    }

    public Player getViewer() {
        return viewer;
    }

    public OfflinePlayer getOfflinePlayer() {
        return offlinePlayer;
    }

    private static class GUIListener implements Listener {

        @EventHandler(priority = EventPriority.LOWEST)
        private void onInventoryClick(InventoryClickEvent evt) {
            if (!(evt.getWhoClicked() instanceof Player)) {
                return;
            }

            if (evt.getRawSlot() == -999) {
                return;
            }

            if (!(evt.getInventory().getHolder() instanceof OfflineEndInterface)) {
                return;
            }

            Player player = (Player) evt.getWhoClicked();
            OfflineEndInterface gui = ACTIVE_GUIS.get(player.getUniqueId());
            if (gui != null) {
                gui.handleClick(evt);
            }
        }

        @EventHandler
        private void onInventoryClose(InventoryCloseEvent evt) {
            if (!(evt.getInventory().getHolder() instanceof OfflineEndInterface)) {
                return;
            }

            if (!(evt.getPlayer() instanceof Player)) {
                return;
            }

            Player player = (Player) evt.getPlayer();
            UUID uuid = player.getUniqueId();
            OfflineEndInterface gui = ACTIVE_GUIS.get(uuid);

            if (gui != null) {
                // 通过 serial 比对确认是同一个 GUI
                OfflineEndInterface holder = (OfflineEndInterface) evt.getInventory().getHolder();
                // 写完再解除登记：解除之后目标就能进服，进服时读到的得是写好的存档
                if (holder.getSerial().equals(gui.getSerial())) {
                    gui.handleClose(evt);
                    ACTIVE_GUIS.remove(uuid, gui);
                }
            }
        }

        @EventHandler
        private void onAsyncPlayerPreLogin(AsyncPlayerPreLoginEvent evt) {
            for (Map.Entry<UUID, OfflineEndInterface> entry : ACTIVE_GUIS.entrySet()) {
                OfflineEndInterface gui = entry.getValue();
                if (!gui.viewer.isOnline()) {
                    ACTIVE_GUIS.remove(entry.getKey(), gui);
                    continue;
                }
                if (evt.getName().equalsIgnoreCase(gui.getOfflinePlayer().getName())) {
                    evt.setLoginResult(AsyncPlayerPreLoginEvent.Result.KICK_OTHER);
                    evt.setKickMessage(IString.color(gui.plugin.getLanguageManager().getMessage("gui.editing-kick")));
                    break;
                }
            }
        }
    }
}