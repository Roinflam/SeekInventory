package com.flameforge.seekinventory.gui;

import com.flameforge.seekinventory.SeekInventory;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import com.flameforge.seekinventory.util.Tasks;
import pers.tany.yukinoaapi.interfacepart.scheduler.IScheduler;
import pers.tany.yukinoaapi.interfacepart.inventory.IInventory;
import pers.tany.yukinoaapi.interfacepart.item.IItem;
import pers.tany.yukinoaapi.interfacepart.other.IRandom;
import pers.tany.yukinoaapi.interfacepart.other.IString;
import pers.tany.yukinoaapi.realizationpart.item.GlassPaneUtil;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author Tany天炎
 */
public class OnlineInterface implements InventoryHolder {

    private static final Map<UUID, OnlineInterface> ACTIVE_GUIS = new ConcurrentHashMap<>();

    private static boolean registered = false;

    private final SeekInventory plugin;

    private final String serial;

    private final Inventory inventory;

    private final Player viewer;

    private final Player target;

    private IScheduler.Task syncTask;

    private ItemStack placeholderItem;

    public static void registerListener(Plugin plugin) {
        if (!registered) {
            Bukkit.getPluginManager().registerEvents(new GUIListener(), plugin);
            registered = true;
        }
    }

    public static void cleanup() {
        for (OnlineInterface gui : ACTIVE_GUIS.values()) {
            gui.stopSyncTask();
        }
        ACTIVE_GUIS.clear();
        registered = false;
    }

    public OnlineInterface(Player viewer, Player target, SeekInventory plugin) {
        this.plugin = plugin;
        this.viewer = viewer;
        this.target = target;
        this.serial = IRandom.createRandomString(8);

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("player", target.getName());
        String title = plugin.getLanguageManager().getMessage("gui.online-inventory-title", placeholders);

        this.inventory = Bukkit.createInventory(this, 45, IString.color(title));

        createPlaceholderItem();

        syncInventoryFromPlayer();

        registerListener(plugin);
        ACTIVE_GUIS.put(viewer.getUniqueId(), this);

        startSyncTask();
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

    private void syncInventoryFromPlayer() {
        inventory.clear();

        for (int i = 0; i < 41; i++) {
            ItemStack itemStack = getPlayerSlot(i);
            if (!IItem.isEmpty(itemStack)) {
                inventory.setItem(i, itemStack);
            }
        }

        for (int i = 41; i < 45; i++) {
            inventory.setItem(i, placeholderItem);
        }
    }

    private void syncInventoryToPlayer() {
        for (int i = 0; i < 41; i++) {
            ItemStack itemStack = inventory.getItem(i);
            setPlayerSlot(i, itemStack);
        }
    }

    private ItemStack getPlayerSlot(int index) {
        try {
            if (index == 36) return target.getInventory().getItem(39);
            if (index == 37) return target.getInventory().getItem(38);
            if (index == 38) return target.getInventory().getItem(37);
            if (index == 39) return target.getInventory().getItem(36);
            return target.getInventory().getItem(index);
        } catch (Exception e) {
            return null;
        }
    }

    private void setPlayerSlot(int index, ItemStack itemStack) {
        try {
            if (index == 36) {
                target.getInventory().setItem(39, itemStack);
            } else if (index == 37) {
                target.getInventory().setItem(38, itemStack);
            } else if (index == 38) {
                target.getInventory().setItem(37, itemStack);
            } else if (index == 39) {
                target.getInventory().setItem(36, itemStack);
            } else {
                target.getInventory().setItem(index, itemStack);
            }
        } catch (Exception ignored) {
        }
    }

    private void startSyncTask() {
        syncTask = IScheduler.runAsyncTimer(plugin, task -> syncInventoryFromPlayer(), 5, 5);
    }

    private void stopSyncTask() {
        if (syncTask != null) {
            syncTask.cancel();
            syncTask = null;
        }
    }

    private void handleClick(InventoryClickEvent evt) {
        if (evt.getRawSlot() >= 41 && evt.getRawSlot() <= 44) {
            evt.setCancelled(true);
            viewer.sendMessage(IString.color(plugin.getLanguageManager().getMessage("gui.placeholder-click-blocked")));
            return;
        }

        if (!viewer.hasPermission("si.edit")) {
            evt.setCancelled(true);
            viewer.sendMessage(IString.color(plugin.getLanguageManager().getMessage("gui.no-edit-permission")));
            return;
        }

        stopSyncTask();

        IScheduler.runAtEntity(plugin, target, this::syncInventoryToPlayer);

        startSyncTask();
    }

    private void handleClose(InventoryCloseEvent evt) {
        stopSyncTask();
    }

    private void handlePlayerQuit(PlayerQuitEvent evt) {
        // 下线事件在目标玩家的线程上，Folia 上查看者可能在别的区域
        Tasks.atEntityNow(plugin, viewer, () -> {
            viewer.closeInventory();

            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("player", target.getName());
            viewer.sendMessage(IString.color(plugin.getLanguageManager().getMessage("gui.target-offline", placeholders)));
        });

        IScheduler.runAtEntityLater(plugin, viewer, () -> {
            if (!viewer.isOnline()) {
                return;
            }
            OfflineInterface offlineInterface = new OfflineInterface(viewer, Bukkit.getOfflinePlayer(target.getName()), plugin);
            offlineInterface.open();
        }, 10);
    }

    public String getSerial() {
        return serial;
    }

    public Player getTarget() {
        return target;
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

            if (!(evt.getInventory().getHolder() instanceof OnlineInterface)) {
                return;
            }

            Player player = (Player) evt.getWhoClicked();
            OnlineInterface gui = ACTIVE_GUIS.get(player.getUniqueId());
            if (gui != null) {
                gui.handleClick(evt);
            }
        }

        @EventHandler
        private void onInventoryClose(InventoryCloseEvent evt) {
            if (!(evt.getInventory().getHolder() instanceof OnlineInterface)) {
                return;
            }

            if (!(evt.getPlayer() instanceof Player)) {
                return;
            }

            Player player = (Player) evt.getPlayer();
            UUID uuid = player.getUniqueId();
            OnlineInterface gui = ACTIVE_GUIS.get(uuid);

            if (gui != null) {
                // 通过 serial 比对确认是同一个 GUI
                OnlineInterface holder = (OnlineInterface) evt.getInventory().getHolder();
                if (holder.getSerial().equals(gui.getSerial())) {
                    ACTIVE_GUIS.remove(uuid);
                    gui.handleClose(evt);
                }
            }
        }

        @EventHandler
        private void onPlayerQuit(PlayerQuitEvent evt) {
            String quitName = evt.getPlayer().getName();

            for (OnlineInterface gui : ACTIVE_GUIS.values()) {
                if (gui.getTarget().getName().equals(quitName)) {
                    gui.handlePlayerQuit(evt);
                    // handlePlayerQuit 中 closeInventory 会触发 onInventoryClose 自动移除
                    break;
                }
            }
        }
    }
}