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

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author Tany天炎
 */
public class OnlineEndInterface implements InventoryHolder {

    private static final Map<UUID, OnlineEndInterface> ACTIVE_GUIS = new ConcurrentHashMap<>();

    private static boolean registered = false;

    private final SeekInventory plugin;

    private final String serial;

    private final Inventory inventory;

    private final Player viewer;

    private final Player target;

    private IScheduler.Task syncTask;

    public static void registerListener(Plugin plugin) {
        if (!registered) {
            Bukkit.getPluginManager().registerEvents(new GUIListener(), plugin);
            registered = true;
        }
    }

    public static void cleanup() {
        for (OnlineEndInterface gui : ACTIVE_GUIS.values()) {
            gui.stopSyncTask();
        }
        ACTIVE_GUIS.clear();
        registered = false;
    }

    public OnlineEndInterface(Player viewer, Player target, SeekInventory plugin) {
        this.plugin = plugin;
        this.viewer = viewer;
        this.target = target;
        this.serial = IRandom.createRandomString(8);

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("player", target.getName());
        String title = plugin.getLanguageManager().getMessage("gui.online-enderchest-title", placeholders);

        this.inventory = Bukkit.createInventory(this, 27, IString.color(title));

        syncEnderChestFromPlayer();

        registerListener(plugin);
        ACTIVE_GUIS.put(viewer.getUniqueId(), this);

        startSyncTask();
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    private void syncEnderChestFromPlayer() {
        inventory.clear();
        for (int i = 0; i < 27; i++) {
            ItemStack itemStack = target.getEnderChest().getItem(i);
            if (!IItem.isEmpty(itemStack)) {
                inventory.setItem(i, itemStack);
            }
        }
    }

    private void syncEnderChestToPlayer() {
        for (int i = 0; i < 27; i++) {
            target.getEnderChest().setItem(i, inventory.getItem(i));
        }
    }

    private void startSyncTask() {
        syncTask = IScheduler.runAsyncTimer(plugin, task -> syncEnderChestFromPlayer(), 5, 5);
    }

    private void stopSyncTask() {
        if (syncTask != null) {
            syncTask.cancel();
            syncTask = null;
        }
    }

    private void handleClick(InventoryClickEvent evt) {
        if (!viewer.hasPermission("si.edit")) {
            evt.setCancelled(true);
            viewer.sendMessage(IString.color(plugin.getLanguageManager().getMessage("gui.no-edit-permission")));
            return;
        }

        stopSyncTask();

        IScheduler.runAtEntity(plugin, target, this::syncEnderChestToPlayer);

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
            viewer.sendMessage(IString.color(plugin.getLanguageManager().getMessage("gui.target-offline-end", placeholders)));
        });

        IScheduler.runAtEntityLater(plugin, viewer, () -> {
            if (!viewer.isOnline()) {
                return;
            }
            OfflineEndInterface offlineEndInterface = new OfflineEndInterface(viewer, Bukkit.getOfflinePlayer(target.getName()), plugin);
            offlineEndInterface.open();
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

            if (!(evt.getInventory().getHolder() instanceof OnlineEndInterface)) {
                return;
            }

            Player player = (Player) evt.getWhoClicked();
            OnlineEndInterface gui = ACTIVE_GUIS.get(player.getUniqueId());
            if (gui != null) {
                gui.handleClick(evt);
            }
        }

        @EventHandler
        private void onInventoryClose(InventoryCloseEvent evt) {
            if (!(evt.getInventory().getHolder() instanceof OnlineEndInterface)) {
                return;
            }

            if (!(evt.getPlayer() instanceof Player)) {
                return;
            }

            Player player = (Player) evt.getPlayer();
            UUID uuid = player.getUniqueId();
            OnlineEndInterface gui = ACTIVE_GUIS.get(uuid);

            if (gui != null) {
                // 通过 serial 比对确认是同一个 GUI
                OnlineEndInterface holder = (OnlineEndInterface) evt.getInventory().getHolder();
                if (holder.getSerial().equals(gui.getSerial())) {
                    ACTIVE_GUIS.remove(uuid);
                    gui.handleClose(evt);
                }
            }
        }

        @EventHandler
        private void onPlayerQuit(PlayerQuitEvent evt) {
            String quitName = evt.getPlayer().getName();

            for (OnlineEndInterface gui : ACTIVE_GUIS.values()) {
                if (gui.getTarget().getName().equals(quitName)) {
                    gui.handlePlayerQuit(evt);
                    // handlePlayerQuit 中 closeInventory 会触发 onInventoryClose 自动移除
                    break;
                }
            }
        }
    }
}