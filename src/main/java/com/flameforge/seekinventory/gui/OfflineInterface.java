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
import pers.tany.yukinoaapi.realizationpart.item.GlassPaneUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author Tany天炎
 */
public class OfflineInterface implements InventoryHolder {

    private static final Map<UUID, OfflineInterface> ACTIVE_GUIS = new ConcurrentHashMap<>();

    private static boolean registered = false;

    public static ConcurrentHashMap<String, ConcurrentHashMap<Integer, ItemStack>> offlineInv = new ConcurrentHashMap<>();

    private final SeekInventory plugin;

    private final String serial;

    private final Inventory inventory;

    private final Player viewer;

    private final OfflinePlayer offlinePlayer;

    private final File playerData;

    // 有物品读不出来时整份只读，关界面也不写回，免得把读不出的和没读到的物品一起覆盖掉
    private boolean loadFailed = false;

    private String readOnlyKey = "offline.read-only-view";

    // 同一名玩家已有别人开着离线界面时只读，两份各自整份写回会互相覆盖、多出物品
    private boolean viewOnly = false;

    private ItemStack placeholderItem;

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
            OfflineInterface gui = ACTIVE_GUIS.remove(uuid);
            if (gui == null || gui.viewer.getOpenInventory().getTopInventory().getHolder() != gui) {
                continue;
            }
            if (!gui.loadFailed && !gui.viewOnly) {
                gui.saveInventoryData();
            }
            gui.viewer.closeInventory();
        }
    }

    public OfflineInterface(Player viewer, OfflinePlayer offlinePlayer, SeekInventory plugin) {
        this.plugin = plugin;
        this.viewer = viewer;
        this.offlinePlayer = offlinePlayer;
        this.serial = IRandom.createRandomString(8);

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("player", offlinePlayer.getName());
        String title = plugin.getLanguageManager().getMessage("gui.offline-inventory-title", placeholders);

        this.inventory = Bukkit.createInventory(this, 45, IString.color(title));

        playerData = PlayerDataFiles.file(offlinePlayer.getUniqueId());

        createPlaceholderItem();

        // 服务端那边上一个离线界面没关就又开了新的：旧界面关闭时序号对不上不会写回，拿走的物品会多出一份，所以先写回再读
        OfflineInterface previous = ACTIVE_GUIS.get(viewer.getUniqueId());
        if (previous != null && !previous.loadFailed && !previous.viewOnly
                && viewer.getOpenInventory().getTopInventory().getHolder() == previous) {
            previous.saveInventoryData();
        }
        if (previous != null) {
            ACTIVE_GUIS.remove(viewer.getUniqueId(), previous);
        }

        loadInventoryData();

        for (int i = 41; i < 45; i++) {
            inventory.setItem(i, placeholderItem);
        }

        for (OfflineInterface other : ACTIVE_GUIS.values()) {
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
            OfflineInterface self = OfflineInterface.this;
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
                viewer.openInventory(new OnlineInterface(viewer, online, plugin).getInventory());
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

    private void createPlaceholderItem() {
        String displayName = plugin.getLanguageManager().getMessage("gui.placeholder-name");
        List<String> loreList = plugin.getLanguageManager().getMessageList("gui.placeholder-lore");

        this.placeholderItem = GlassPaneUtil.getGlassPane(1) // 1 = 橙色
                .setDisplayName(displayName)
                .setLore(loreList)
                .getItemStack();
    }

    private void loadInventoryData() {
        if (offlineInv.containsKey(offlinePlayer.getName())) {
            ConcurrentHashMap<Integer, ItemStack> cachedData = offlineInv.get(offlinePlayer.getName());
            for (int index : cachedData.keySet()) {
                inventory.setItem(index, cachedData.get(index));
            }
            return;
        }

        // NBTFile 遇到不存在的文件会新建一个空的，界面显示为空、编辑写进服务端不读的文件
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
            boolean equipmentCompound = PlayerDataFiles.usesEquipmentCompound(nbtFile);

            if (equipmentCompound && nbtFile.hasKey("equipment")) {
                NBTCompound equipment = nbtFile.getCompound("equipment");
                for (int i = 0; i < PlayerDataFiles.EQUIPMENT_KEYS.length; i++) {
                    String key = PlayerDataFiles.EQUIPMENT_KEYS[i];
                    if (equipment.hasKey(key)) {
                        int guiIndex = guiIndexOfLegacySlot(PlayerDataFiles.EQUIPMENT_LEGACY_SLOTS[i]);
                        inventory.setItem(guiIndex, readItem(equipment.getCompound(key), key));
                    }
                }
            }

            // 新格式下服务端不认 100~103 / -106 槽，旧版插件写进这里的盔甲玩家进服就没了，挪到界面里能存住的位置
            List<ItemStack> misplaced = new ArrayList<>();
            for (NBTCompound nbtCompound : nbtFile.getCompoundList("Inventory")) {
                int index = nbtCompound.getInteger("Slot");
                if (index >= 0 && index < 36) {
                    inventory.setItem(index, readItem(nbtCompound, "slot " + index));
                    continue;
                }
                int guiIndex = guiIndexOfLegacySlot(index);
                if (guiIndex < 0) {
                    continue;
                }
                ItemStack itemStack = readItem(nbtCompound, "slot " + index);
                if (equipmentCompound && !IItem.isEmpty(inventory.getItem(guiIndex))) {
                    misplaced.add(itemStack);
                } else {
                    inventory.setItem(guiIndex, itemStack);
                }
            }
            for (ItemStack itemStack : misplaced) {
                int free = firstEmptyMainSlot();
                if (free < 0) {
                    throw new IllegalStateException("no free slot for misplaced equipment");
                }
                inventory.setItem(free, itemStack);
            }
        } catch (Exception e) {
            loadFailed = true;
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("player", offlinePlayer.getName());
            placeholders.put("error", e.getMessage());
            plugin.sendError(plugin.getLanguageManager().getMessage("offline.load-inventory-failed", placeholders));
            e.printStackTrace();
        }
    }

    private void handleClick(InventoryClickEvent evt) {
        if (evt.getRawSlot() >= 41 && evt.getRawSlot() <= 44) {
            evt.setCancelled(true);
            viewer.sendMessage(IString.color(plugin.getLanguageManager().getMessage("gui.placeholder-click-blocked")));
            return;
        }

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
            saveInventoryData();
        }
    }

    private void saveInventoryData() {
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
                NBTCompoundList nbtListCompounds = nbtFile.getCompoundList("Inventory");
                nbtListCompounds.clear();
                boolean equipmentCompound = PlayerDataFiles.usesEquipmentCompound(nbtFile);
                int listedSlots = equipmentCompound ? 36 : 41;

                for (int i = 0; i < listedSlots; i++) {
                    ItemStack itemStack = inventory.getItem(i);
                    if (!IItem.isEmpty(itemStack)) {
                        int slot = convertToNBTSlot(i);
                        NBTCompound nbtCompound = new NBTContainer(IItem.getItemNBT(itemStack));
                        nbtCompound.setInteger("Slot", slot);
                        nbtListCompounds.addCompound(nbtCompound);
                    }
                }

                if (equipmentCompound) {
                    NBTCompound equipment = nbtFile.getOrCreateCompound("equipment");
                    for (int i = 0; i < PlayerDataFiles.EQUIPMENT_KEYS.length; i++) {
                        String key = PlayerDataFiles.EQUIPMENT_KEYS[i];
                        equipment.removeKey(key);
                        ItemStack itemStack = inventory.getItem(guiIndexOfLegacySlot(PlayerDataFiles.EQUIPMENT_LEGACY_SLOTS[i]));
                        if (!IItem.isEmpty(itemStack)) {
                            equipment.getOrCreateCompound(key).mergeCompound(new NBTContainer(IItem.getItemNBT(itemStack)));
                        }
                    }
                    if (equipment.getKeys().isEmpty()) {
                        nbtFile.removeKey("equipment");
                    }
                }
                return true;
            });
            offlineInv.remove(offlinePlayer.getName());

            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("player", offlinePlayer.getName());
            plugin.sendMessage(plugin.getLanguageManager().getMessage("offline.save-inventory-success", placeholders));

        } catch (Exception e) {
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("player", offlinePlayer.getName());
            placeholders.put("error", e.getMessage());
            plugin.sendWarning(plugin.getLanguageManager().getMessage("offline.save-inventory-failed", placeholders));

            ConcurrentHashMap<Integer, ItemStack> cachedData = new ConcurrentHashMap<>();
            for (int i = 0; i < 41; i++) {
                ItemStack item = inventory.getItem(i);
                cachedData.put(i, item == null ? new ItemBuilder(Material.AIR).getItemStack() : item);
            }
            offlineInv.put(offlinePlayer.getName(), cachedData);
        }
    }

    private int firstEmptyMainSlot() {
        for (int i = 0; i < 36; i++) {
            if (IItem.isEmpty(inventory.getItem(i))) {
                return i;
            }
        }
        return -1;
    }

    // 卸掉的模组物品在新版 NBT-API 里读出来是空气，不当成读取失败的话关界面写回时就被删了
    private static ItemStack readItem(NBTCompound compound, String where) {
        ItemStack itemStack = NBTItem.convertNBTtoItem(compound);
        if (IItem.isEmpty(itemStack)) {
            throw new IllegalStateException(where + " unreadable");
        }
        return itemStack;
    }

    private static int guiIndexOfLegacySlot(int slot) {
        switch (slot) {
            case 103: return 36;
            case 102: return 37;
            case 101: return 38;
            case 100: return 39;
            case -106: return 40;
            default: return -1;
        }
    }

    private int convertToNBTSlot(int index) {
        if (index < 36) return index;
        if (index == 36) return 103;
        if (index == 37) return 102;
        if (index == 38) return 101;
        if (index == 39) return 100;
        if (index == 40) return -106;
        return 999;
    }

    public String getSerial() {
        return serial;
    }

    public static boolean isEditing(UUID target) {
        for (OfflineInterface gui : ACTIVE_GUIS.values()) {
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

            if (!(evt.getInventory().getHolder() instanceof OfflineInterface)) {
                return;
            }

            Player player = (Player) evt.getWhoClicked();
            OfflineInterface gui = ACTIVE_GUIS.get(player.getUniqueId());
            if (gui != null) {
                gui.handleClick(evt);
            }
        }

        @EventHandler
        private void onInventoryClose(InventoryCloseEvent evt) {
            if (!(evt.getInventory().getHolder() instanceof OfflineInterface)) {
                return;
            }

            if (!(evt.getPlayer() instanceof Player)) {
                return;
            }

            Player player = (Player) evt.getPlayer();
            UUID uuid = player.getUniqueId();
            OfflineInterface gui = ACTIVE_GUIS.get(uuid);

            if (gui != null) {
                // 通过 serial 比对确认是同一个 GUI
                OfflineInterface holder = (OfflineInterface) evt.getInventory().getHolder();
                // 写完再解除登记：解除之后目标就能进服，进服时读到的得是写好的存档
                if (holder.getSerial().equals(gui.getSerial())) {
                    gui.handleClose(evt);
                    ACTIVE_GUIS.remove(uuid, gui);
                }
            }
        }

        @EventHandler
        private void onAsyncPlayerPreLogin(AsyncPlayerPreLoginEvent evt) {
            for (Map.Entry<UUID, OfflineInterface> entry : ACTIVE_GUIS.entrySet()) {
                OfflineInterface gui = entry.getValue();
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