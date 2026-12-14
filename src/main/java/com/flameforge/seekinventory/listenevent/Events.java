package com.flameforge.seekinventory.listenevent;

import com.flameforge.seekinventory.SeekInventory;
import com.flameforge.seekinventory.claim.ClaimGrant;
import com.flameforge.seekinventory.gui.ClaimMenuInterface;
import com.flameforge.seekinventory.gui.OfflineEndInterface;
import com.flameforge.seekinventory.gui.OfflineInterface;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import pers.tany.yukinoaapi.interfacepart.scheduler.IScheduler;
import pers.tany.yukinoaapi.interfacepart.other.IString;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author Tany天炎
 */
public class Events implements Listener {

    private final SeekInventory plugin;

    public Events(SeekInventory plugin) {
        this.plugin = plugin;
    }

    // 进服 3 秒后再提醒，避开登录插件和公告刷屏
    @EventHandler
    private void onClaimReminder(PlayerJoinEvent evt) {
        if (!plugin.getConfigManager().isClaimJoinReminder() || plugin.getClaimManager() == null) {
            return;
        }
        final Player player = evt.getPlayer();
        IScheduler.runAtEntityLater(plugin, player, new Runnable() {
            @Override
            public void run() {
                if (!player.isOnline()) {
                    return;
                }
                List<ClaimGrant> grants = plugin.getClaimManager().getUsableGrants(player.getName());
                if (grants.isEmpty()) {
                    return;
                }
                StringBuilder detail = new StringBuilder();
                for (ClaimGrant grant : grants) {
                    if (detail.length() > 0) {
                        detail.append("§7、");
                    }
                    detail.append("§a").append(plugin.getClaimReporter().getTypeDisplay(grant.getGrantType()))
                            .append(" §e").append(grant.getRemaining()).append("§7");
                }
                Map<String, String> placeholders = new HashMap<>();
                placeholders.put("detail", detail.toString());
                player.sendMessage(IString.color(
                        plugin.getLanguageManager().getMessage("claim.join-reminder", placeholders)));
                ClaimMenuInterface.sendOpenButton(plugin, player, grants.get(0).getGrantType());
            }
        }, 60L);
    }

    @EventHandler
    private void onPlayerJoin(PlayerJoinEvent evt) {
        Player player = evt.getPlayer();

        Runnable sync = new Runnable() {
            @Override
            public void run() {
                if (OfflineInterface.offlineInv.containsKey(player.getName())) {
                    ConcurrentHashMap<Integer, ItemStack> invData = OfflineInterface.offlineInv.get(player.getName());
                    syncInventory(player, invData);
                    OfflineInterface.offlineInv.remove(player.getName());

                    Map<String, String> placeholders = new HashMap<>();
                    placeholders.put("player", player.getName());
                    plugin.sendMessage(plugin.getLanguageManager().getMessage("offline.sync-inventory-success", placeholders));
                }

                if (OfflineEndInterface.offlineEndInv.containsKey(player.getName())) {
                    ConcurrentHashMap<Integer, ItemStack> endData = OfflineEndInterface.offlineEndInv.get(player.getName());
                    syncEnderChest(player, endData);
                    OfflineEndInterface.offlineEndInv.remove(player.getName());

                    Map<String, String> placeholders = new HashMap<>();
                    placeholders.put("player", player.getName());
                    plugin.sendMessage(plugin.getLanguageManager().getMessage("offline.sync-enderchest-success", placeholders));
                }
            }
        };
        // 写回的是这名玩家的背包，Folia 上要在他自己的线程里做
        if (IScheduler.isFolia()) {
            IScheduler.runAtEntity(plugin, player, sync);
        } else {
            IScheduler.runAsync(plugin, sync);
        }
    }

    private void syncInventory(Player player, ConcurrentHashMap<Integer, ItemStack> invData) {
        for (int index : invData.keySet()) {
            int targetSlot = convertSlotIndex(index);
            try {
                player.getInventory().setItem(targetSlot, invData.get(index));
            } catch (Exception e) {
                Map<String, String> placeholders = new HashMap<>();
                placeholders.put("slot", String.valueOf(index));
                placeholders.put("error", e.getMessage());
                plugin.sendError(plugin.getLanguageManager().getMessage("offline.sync-inventory-slot-failed", placeholders));
            }
        }
    }

    private void syncEnderChest(Player player, ConcurrentHashMap<Integer, ItemStack> endData) {
        for (int index : endData.keySet()) {
            try {
                player.getEnderChest().setItem(index, endData.get(index));
            } catch (Exception e) {
                Map<String, String> placeholders = new HashMap<>();
                placeholders.put("slot", String.valueOf(index));
                placeholders.put("error", e.getMessage());
                plugin.sendError(plugin.getLanguageManager().getMessage("offline.sync-enderchest-slot-failed", placeholders));
            }
        }
    }

    private int convertSlotIndex(int index) {
        if (index == 36) return 39;
        if (index == 37) return 38;
        if (index == 38) return 37;
        if (index == 39) return 36;
        return index;
    }
}