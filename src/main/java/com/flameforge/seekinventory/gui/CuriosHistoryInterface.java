package com.flameforge.seekinventory.gui;

import com.flameforge.seekinventory.SeekInventory;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import pers.tany.yukinoaapi.interfacepart.other.IRandom;
import pers.tany.yukinoaapi.interfacepart.other.IString;
import pers.tany.yukinoaapi.realizationpart.builder.ItemBuilder;
import pers.tany.yukinoaapi.realizationpart.item.GlassPaneUtil;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author Tany天炎
 */
public class CuriosHistoryInterface implements InventoryHolder {

    private static final Map<UUID, CuriosHistoryInterface> ACTIVE_GUIS = new ConcurrentHashMap<>();

    private static boolean registered = false;

    private static final int ITEMS_PER_PAGE = 45;

    private final SeekInventory plugin;

    private final String serial;

    private final Inventory inventory;

    private final Player viewer;

    private final List<ItemStack> items;

    private int currentPage;

    private final int totalPages;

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

    public CuriosHistoryInterface(Player viewer, List<ItemStack> items, String targetName,
                                  SeekInventory plugin) {
        this.plugin = plugin;
        this.viewer = viewer;
        this.items = items;
        this.serial = IRandom.createRandomString(8);
        this.currentPage = 0;
        this.totalPages = Math.max(1, (int) Math.ceil((double) items.size() / ITEMS_PER_PAGE));

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("player", targetName);
        String title = plugin.getLanguageManager().getMessage("gui.history-curios-title", placeholders);
        this.inventory = Bukkit.createInventory(this, 54, IString.color(title));

        registerListener(plugin);
        ACTIVE_GUIS.put(viewer.getUniqueId(), this);

        renderPage();
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    private void renderPage() {
        for (int i = 0; i < ITEMS_PER_PAGE; i++) {
            inventory.setItem(i, null);
        }

        int startIndex = currentPage * ITEMS_PER_PAGE;
        int endIndex = Math.min(startIndex + ITEMS_PER_PAGE, items.size());

        for (int i = startIndex; i < endIndex; i++) {
            inventory.setItem(i - startIndex, items.get(i));
        }

        renderNavigationBar();
    }

    private void renderNavigationBar() {
        ItemStack filler = GlassPaneUtil.getGlassPane(1) // 1 = 橙色
                .setDisplayName(plugin.getLanguageManager().getMessage("gui.curios-filler-name"))
                .setLore(plugin.getLanguageManager().getMessageList("gui.curios-filler-lore"))
                .getItemStack();
        for (int i = 45; i < 54; i++) {
            inventory.setItem(i, filler);
        }

        if (currentPage > 0) {
            ItemStack prevButton = GlassPaneUtil.getGlassPane(5) // 5 = 绿色
                    .setDisplayName(plugin.getLanguageManager().getMessage("gui.curios-prev-page"))
                    .setLore(plugin.getLanguageManager().getMessageList("gui.curios-prev-lore"))
                    .getItemStack();
            inventory.setItem(45, prevButton);
        } else {
            ItemStack disabledPrev = GlassPaneUtil.getGlassPane(7) // 7 = 灰色
                    .setDisplayName(plugin.getLanguageManager().getMessage("gui.curios-no-prev"))
                    .setLore(plugin.getLanguageManager().getMessageList("gui.curios-disabled-lore"))
                    .getItemStack();
            inventory.setItem(45, disabledPrev);
        }

        Map<String, String> pagePlaceholders = new HashMap<>();
        pagePlaceholders.put("page", String.valueOf(currentPage + 1));
        pagePlaceholders.put("total", String.valueOf(totalPages));
        pagePlaceholders.put("count", String.valueOf(items.size()));

        List<String> pageLoreRaw = plugin.getLanguageManager().getMessageList("gui.curios-page-lore");
        List<String> pageLore = new ArrayList<>();
        for (String line : pageLoreRaw) {
            pageLore.add(line
                    .replace("{page}", String.valueOf(currentPage + 1))
                    .replace("{total}", String.valueOf(totalPages))
                    .replace("{count}", String.valueOf(items.size())));
        }

        ItemStack pageInfo = new ItemBuilder(Material.PAPER)
                .setDisplayName(plugin.getLanguageManager().getMessage("gui.curios-page-info", pagePlaceholders))
                .setLore(pageLore)
                .getItemStack();
        inventory.setItem(49, pageInfo);

        if (currentPage < totalPages - 1) {
            ItemStack nextButton = GlassPaneUtil.getGlassPane(5) // 5 = 绿色
                    .setDisplayName(plugin.getLanguageManager().getMessage("gui.curios-next-page"))
                    .setLore(plugin.getLanguageManager().getMessageList("gui.curios-next-lore"))
                    .getItemStack();
            inventory.setItem(53, nextButton);
        } else {
            ItemStack disabledNext = GlassPaneUtil.getGlassPane(7) // 7 = 灰色
                    .setDisplayName(plugin.getLanguageManager().getMessage("gui.curios-no-next"))
                    .setLore(plugin.getLanguageManager().getMessageList("gui.curios-disabled-lore"))
                    .getItemStack();
            inventory.setItem(53, disabledNext);
        }
    }

    private void handleClick(InventoryClickEvent evt) {
        int rawSlot = evt.getRawSlot();

        if (rawSlot >= 45 && rawSlot <= 53) {
            evt.setCancelled(true);

            if (rawSlot == 45 && currentPage > 0) {
                currentPage--;
                renderPage();
            } else if (rawSlot == 53 && currentPage < totalPages - 1) {
                currentPage++;
                renderPage();
            }
            return;
        }

        // 物品区和玩家背包随便拿，管理员要取出来给玩家补饰品
    }

    public String getSerial() {
        return serial;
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
            if (!(evt.getInventory().getHolder() instanceof CuriosHistoryInterface)) {
                return;
            }

            Player player = (Player) evt.getWhoClicked();
            CuriosHistoryInterface gui = ACTIVE_GUIS.get(player.getUniqueId());
            if (gui != null) {
                gui.handleClick(evt);
            }
        }

        @EventHandler
        private void onInventoryClose(InventoryCloseEvent evt) {
            if (!(evt.getInventory().getHolder() instanceof CuriosHistoryInterface)) {
                return;
            }
            if (!(evt.getPlayer() instanceof Player)) {
                return;
            }

            Player player = (Player) evt.getPlayer();
            UUID uuid = player.getUniqueId();
            CuriosHistoryInterface gui = ACTIVE_GUIS.get(uuid);

            if (gui != null) {
                CuriosHistoryInterface holder = (CuriosHistoryInterface) evt.getInventory().getHolder();
                if (holder.getSerial().equals(gui.getSerial())) {
                    ACTIVE_GUIS.remove(uuid);
                }
            }
        }
    }
}