package com.flameforge.seekinventory.gui;

import com.flameforge.seekinventory.util.VersionCompat;
import com.flameforge.seekinventory.SeekInventory;
import com.flameforge.seekinventory.claim.ClaimGrant;
import com.flameforge.seekinventory.claim.ClaimLog;
import com.flameforge.seekinventory.claim.ClaimManager;
import com.flameforge.seekinventory.config.DataManager;
import org.bukkit.Bukkit;
import pers.tany.yukinoaapi.interfacepart.scheduler.IScheduler;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import pers.tany.yukinoaapi.interfacepart.item.IItem;
import pers.tany.yukinoaapi.interfacepart.other.IRandom;
import pers.tany.yukinoaapi.interfacepart.other.IString;
import pers.tany.yukinoaapi.realizationpart.builder.ItemBuilder;
import pers.tany.yukinoaapi.realizationpart.item.GlassPaneUtil;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author Tany天炎
 */
public class ClaimInterface implements InventoryHolder {

    private static final Map<UUID, ClaimInterface> ACTIVE_GUIS = new ConcurrentHashMap<>();

    private static boolean registered = false;

    private static final int ITEMS_PER_PAGE = 45;

    private static final int RULE_PANE_COUNT = 4;

    // 黄 / 橙 / 红 / 品红
    private static final int[] RULE_PANE_COLORS = {4, 1, 14, 2};

    private static final int[] ENDERCHEST_RULE_SLOTS = {28, 30, 32, 34};

    private static final int[] CURIOS_RULE_SLOTS = {47, 48, 50, 51};

    private final SeekInventory plugin;

    private final String serial;

    private final Inventory inventory;

    private final Player viewer;

    private final String type;

    private final long snapshotId;

    private final long snapshotTime;

    private final boolean paged;

    private final int guiSize;

    private final List<Integer> globalIndexes;

    private final LinkedHashMap<Integer, ItemStack> itemMap;

    // 和 ClaimManager 的内存缓存是同一个对象
    private final Set<Integer> takenSlots;

    private int currentPage;

    private final int totalPages;

    private final LinkedHashMap<String, Integer> sessionItems = new LinkedHashMap<>();

    private int sessionCount;

    private boolean reported;

    private boolean backToMenu;

    private int menuPage;

    private final SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm");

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

    // 必须在主线程调用
    public ClaimInterface(Player viewer, ClaimManager.SnapshotEntry entry,
                          LinkedHashMap<Integer, ItemStack> itemMap,
                          Set<Integer> takenSlots, SeekInventory plugin) {
        this.plugin = plugin;
        this.viewer = viewer;
        this.type = entry.getType();
        this.snapshotId = entry.getId();
        this.snapshotTime = entry.getCreatedAt();
        this.itemMap = itemMap;
        this.takenSlots = takenSlots;
        this.globalIndexes = new ArrayList<>(itemMap.keySet());
        this.serial = IRandom.createRandomString(8);
        this.currentPage = 0;

        // 背包、末影箱格数固定，一屏放得下，布局和管理员界面一致；饰品栏数量没准，只能分页
        if (DataManager.TYPE_CURIOS.equals(this.type)) {
            this.paged = true;
            this.guiSize = 54;
            this.totalPages = Math.max(1, (int) Math.ceil((double) globalIndexes.size() / ITEMS_PER_PAGE));
        } else {
            this.paged = false;
            // 背包 45 格里 41-44 本来空着，直接放规则板；末影箱只有 27 格，补一行（27 -> 36）放规则说明
            this.guiSize = DataManager.TYPE_INVENTORY.equals(this.type) ? 45 : 36;
            this.totalPages = 1;
        }

        Map<String, String> ph = new HashMap<>();
        ph.put("type", plugin.getClaimReporter().getTypeDisplay(type));
        ph.put("time", dateFormat.format(new Date(snapshotTime * 1000L)));
        String title = plugin.getLanguageManager().getMessage("claim.gui-title", ph);

        this.inventory = Bukkit.createInventory(this, guiSize, IString.color(title));

        registerListener(plugin);
        ACTIVE_GUIS.put(viewer.getUniqueId(), this);

        renderPage();
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public void setBackToMenu(int page) {
        this.backToMenu = true;
        this.menuPage = page;
    }

    private void renderPage() {
        if (paged) {
            renderPagedItems();
            renderNavigationBar();
        } else {
            renderDirectItems();
        }
    }

    private void renderPagedItems() {
        for (int i = 0; i < ITEMS_PER_PAGE; i++) {
            inventory.setItem(i, null);
        }

        int start = currentPage * ITEMS_PER_PAGE;
        int end = Math.min(start + ITEMS_PER_PAGE, globalIndexes.size());

        for (int i = start; i < end; i++) {
            int globalIndex = globalIndexes.get(i);
            inventory.setItem(i - start, buildSlotItem(globalIndex));
        }
    }

    private void renderDirectItems() {
        for (int slot = 0; slot < guiSize; slot++) {
            ItemStack item = itemMap.get(slot);
            inventory.setItem(slot, item == null ? null : buildSlotItem(slot));
        }

        renderRuleArea();
    }

    private void renderRuleArea() {
        if (DataManager.TYPE_INVENTORY.equals(type)) {
            for (int i = 0; i < RULE_PANE_COUNT; i++) {
                inventory.setItem(41 + i, buildRulePane(i));
            }
            return;
        }

        ItemStack filler = buildFiller();
        for (int slot = 27; slot < 36; slot++) {
            inventory.setItem(slot, filler);
        }
        for (int i = 0; i < RULE_PANE_COUNT; i++) {
            inventory.setItem(ENDERCHEST_RULE_SLOTS[i], buildRulePane(i));
        }
    }

    private ItemStack buildRulePane(int index) {
        String key = "claim.rule" + (index + 1);
        return GlassPaneUtil.getGlassPane(RULE_PANE_COLORS[index])
                .setDisplayName(plugin.getLanguageManager().getMessage(key + "-name"))
                .setLore(plugin.getLanguageManager().getMessageList(key + "-lore"))
                .getItemStack();
    }

    private ItemStack buildSlotItem(int globalIndex) {
        ItemStack origin = itemMap.get(globalIndex);
        if (origin == null) {
            return null;
        }
        return takenSlots.contains(globalIndex) ? buildTakenMarker(origin) : withTakeHint(origin);
    }

    // 只改展示用的副本，发放时用的是 itemMap 里的原件
    private ItemStack withTakeHint(ItemStack origin) {
        ItemStack display = origin.clone();
        ItemMeta meta = display.getItemMeta();
        if (meta == null) {
            return origin;
        }
        List<String> lore = meta.hasLore() && meta.getLore() != null
                ? new ArrayList<>(meta.getLore()) : new ArrayList<String>();
        lore.addAll(plugin.getLanguageManager().getMessageList("claim.item-hint-lore"));
        meta.setLore(lore);
        display.setItemMeta(meta);
        return display;
    }

    private ItemStack buildFiller() {
        return GlassPaneUtil.getGlassPane(14) // 14 = 红色
                .setDisplayName(plugin.getLanguageManager().getMessage("claim.filler-name"))
                .setLore(plugin.getLanguageManager().getMessageList("claim.filler-lore"))
                .getItemStack();
    }

    private ItemStack buildTakenMarker(ItemStack origin) {
        List<String> lore = new ArrayList<>();
        Map<String, String> ph = new HashMap<>();
        ph.put("item", getDisplayName(origin));
        lore.add(plugin.getLanguageManager().getMessage("claim.taken-lore-item", ph));
        lore.addAll(plugin.getLanguageManager().getMessageList("claim.taken-lore"));

        return GlassPaneUtil.getGlassPane(7) // 7 = 灰色
                .setDisplayName(plugin.getLanguageManager().getMessage("claim.taken-name"))
                .setLore(lore)
                .getItemStack();
    }

    private void renderNavigationBar() {
        ItemStack filler = buildFiller();
        for (int i = 45; i < 54; i++) {
            inventory.setItem(i, filler);
        }

        // 规则板分在页码两侧，不占 45 / 49 / 53 三个功能槽
        for (int i = 0; i < RULE_PANE_COUNT; i++) {
            inventory.setItem(CURIOS_RULE_SLOTS[i], buildRulePane(i));
        }

        if (currentPage > 0) {
            inventory.setItem(45, GlassPaneUtil.getGlassPane(5) // 5 = 绿色
                    .setDisplayName(plugin.getLanguageManager().getMessage("claim.prev-page"))
                    .setLore(plugin.getLanguageManager().getMessageList("claim.prev-lore"))
                    .getItemStack());
        } else {
            inventory.setItem(45, GlassPaneUtil.getGlassPane(7)
                    .setDisplayName(plugin.getLanguageManager().getMessage("claim.no-prev"))
                    .setLore(plugin.getLanguageManager().getMessageList("claim.disabled-lore"))
                    .getItemStack());
        }

        ClaimGrant grant = plugin.getClaimManager().getUsableGrant(viewer.getName(), type);
        int remaining = grant == null ? 0 : grant.getRemaining();

        Map<String, String> ph = new HashMap<>();
        ph.put("page", String.valueOf(currentPage + 1));
        ph.put("total", String.valueOf(totalPages));
        ph.put("remaining", String.valueOf(remaining));
        ph.put("count", String.valueOf(globalIndexes.size()));

        List<String> infoLore = new ArrayList<>();
        for (String line : plugin.getLanguageManager().getMessageList("claim.info-lore")) {
            infoLore.add(line
                    .replace("{page}", String.valueOf(currentPage + 1))
                    .replace("{total}", String.valueOf(totalPages))
                    .replace("{remaining}", String.valueOf(remaining))
                    .replace("{count}", String.valueOf(globalIndexes.size())));
        }

        inventory.setItem(49, new ItemBuilder(Material.PAPER)
                .setDisplayName(plugin.getLanguageManager().getMessage("claim.info-name", ph))
                .setLore(infoLore)
                .getItemStack());

        if (currentPage < totalPages - 1) {
            inventory.setItem(53, GlassPaneUtil.getGlassPane(5)
                    .setDisplayName(plugin.getLanguageManager().getMessage("claim.next-page"))
                    .setLore(plugin.getLanguageManager().getMessageList("claim.next-lore"))
                    .getItemStack());
        } else {
            inventory.setItem(53, GlassPaneUtil.getGlassPane(7)
                    .setDisplayName(plugin.getLanguageManager().getMessage("claim.no-next"))
                    .setLore(plugin.getLanguageManager().getMessageList("claim.disabled-lore"))
                    .getItemStack());
        }
    }

    // 先无条件取消，再决定领取还是翻页；不然 Shift 转移、数字键换位、丢弃都能把物品塞进假容器里弄丢
    private void handleClick(InventoryClickEvent evt) {
        evt.setCancelled(true);

        int rawSlot = evt.getRawSlot();

        if (rawSlot < 0 || rawSlot >= guiSize) {
            return;
        }

        if (paged && rawSlot >= ITEMS_PER_PAGE) {
            if (rawSlot == 45 && currentPage > 0) {
                currentPage--;
                renderPage();
            } else if (rawSlot == 53 && currentPage < totalPages - 1) {
                currentPage++;
                renderPage();
            }
            return;
        }

        int globalIndex = resolveGlobalIndex(rawSlot);

        if (globalIndex < 0 || !itemMap.containsKey(globalIndex)) {
            return;
        }

        if (evt.getClick() != ClickType.SHIFT_LEFT) {
            sendMessage("claim.click-hint");
            return;
        }

        handleTake(globalIndex);
    }

    private int resolveGlobalIndex(int rawSlot) {
        if (!paged) {
            return rawSlot;
        }
        int listIndex = currentPage * ITEMS_PER_PAGE + rawSlot;
        if (listIndex < 0 || listIndex >= globalIndexes.size()) {
            return -1;
        }
        return globalIndexes.get(listIndex);
    }

    private void handleTake(int globalIndex) {
        ItemStack origin = itemMap.get(globalIndex);
        if (origin == null) {
            return;
        }

        if (takenSlots.contains(globalIndex)) {
            sendMessage("claim.already-taken");
            renderPage();
            return;
        }

        // 放不下就拒绝，不往地上掉
        if (!hasEnoughSpace(origin)) {
            sendMessage("claim.inventory-full");
            return;
        }

        ClaimManager.ConsumeResult result =
                plugin.getClaimManager().tryConsume(viewer.getName(), type, snapshotId, globalIndex);

        switch (result) {
            case NO_GRANT:
                sendMessage("claim.no-grant");
                closeLater();
                return;
            case EXPIRED:
                sendMessage("claim.grant-expired");
                closeLater();
                return;
            case EXHAUSTED:
                sendMessage("claim.grant-exhausted");
                closeLater();
                return;
            case ALREADY_TAKEN:
                sendMessage("claim.already-taken");
                renderPage();
                return;
            default:
                break;
        }

        ItemStack give = origin.clone();
        Map<Integer, ItemStack> leftover = viewer.getInventory().addItem(give);
        if (!leftover.isEmpty()) {
            // 前面查过空间，按理不会走到这；兜底掉落，免得物品凭空消失
            for (ItemStack rest : leftover.values()) {
                viewer.getWorld().dropItemNaturally(viewer.getLocation(), rest);
            }
        }
        viewer.updateInventory();

        // 日志用去色名称，颜色码存进库会污染上报文本
        String plainName = getPlainName(origin);
        sessionItems.put(plainName, sessionItems.getOrDefault(plainName, 0) + origin.getAmount());
        sessionCount++;

        ClaimGrant grant = plugin.getClaimManager().getUsableGrant(viewer.getName(), type);
        int remaining = grant == null ? 0 : grant.getRemaining();

        Map<String, String> ph = new HashMap<>();
        ph.put("item", getDisplayName(origin));
        ph.put("amount", String.valueOf(origin.getAmount()));
        ph.put("remaining", String.valueOf(remaining));
        viewer.sendMessage(IString.color(
                plugin.getLanguageManager().getMessage("claim.take-success", ph)));

        renderPage();

        if (remaining <= 0) {
            sendMessage("claim.depleted-close");
            closeLater();
        }
    }

    private boolean hasEnoughSpace(ItemStack stack) {
        int need = stack.getAmount();
        int max = Math.max(1, stack.getMaxStackSize());

        ItemStack[] contents = VersionCompat.getStorageContents(viewer.getInventory());
        for (ItemStack slot : contents) {
            if (slot == null || slot.getType() == Material.AIR) {
                need -= max;
            } else if (slot.isSimilar(stack)) {
                need -= Math.max(0, max - slot.getAmount());
            }
            if (need <= 0) {
                return true;
            }
        }
        return need <= 0;
    }

    // 延迟 1 tick 关：在事件处理中途直接关容器会让客户端出问题
    private void closeLater() {
        IScheduler.runAtEntity(plugin, viewer, new Runnable() {
            @Override
            public void run() {
                if (viewer.isOnline()) {
                    viewer.closeInventory();
                }
            }
        });
    }

    private void handleClose(boolean quit) {
        if (!quit && backToMenu) {
            reopenMenuLater();
        }
        if (reported || sessionCount <= 0) {
            reported = true;
            return;
        }
        reported = true;

        StringBuilder summary = new StringBuilder();
        for (Map.Entry<String, Integer> entry : sessionItems.entrySet()) {
            if (summary.length() > 0) {
                summary.append("、");
            }
            summary.append(entry.getKey()).append("×").append(entry.getValue());
        }

        ClaimGrant grant = plugin.getClaimManager().getGrant(viewer.getName(), type);
        int remainingAfter = (grant == null || !grant.isUsable()) ? 0 : grant.getRemaining();

        ClaimLog log = new ClaimLog(-1L, viewer.getName(), type, snapshotId, snapshotTime,
                summary.toString(), sessionCount, remainingAfter,
                System.currentTimeMillis() / 1000L);

        plugin.getClaimReporter().submit(log);
    }

    // 关闭可能是按 ESC，也可能是别的插件或命令开了新界面；玩家此刻什么都没开才回列表，不抢别人的界面
    private void reopenMenuLater() {
        IScheduler.runAtEntity(plugin, viewer, new Runnable() {
            @Override
            public void run() {
                if (!viewer.isOnline() || !ClaimMenuInterface.isIdle(viewer)) {
                    return;
                }
                if (plugin.getClaimManager().getUsableGrants(viewer.getName()).isEmpty()) {
                    return;
                }
                ClaimMenuInterface.open(plugin, viewer, type, menuPage);
            }
        });
    }

    private String getDisplayName(ItemStack stack) {
        if (stack == null) {
            return "?";
        }
        String name = IItem.getName(stack);
        if (name == null || name.isEmpty()) {
            return stack.getType().name();
        }
        return name;
    }

    private String getPlainName(ItemStack stack) {
        return stripColor(getDisplayName(stack));
    }

    private String stripColor(String input) {
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '\u00A7' && i + 1 < input.length()) {
                i++;
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private void sendMessage(String path) {
        viewer.sendMessage(IString.color(plugin.getLanguageManager().getMessage(path)));
    }

    public String getSerial() {
        return serial;
    }

    public void sendOpenWarning() {
        ClaimGrant grant = plugin.getClaimManager().getUsableGrant(viewer.getName(), type);
        String remaining = String.valueOf(grant == null ? 0 : grant.getRemaining());
        String count = String.valueOf(itemMap.size());

        for (String line : plugin.getLanguageManager().getMessageList("claim.open-warning")) {
            viewer.sendMessage(IString.color(line
                    .replace("{remaining}", remaining)
                    .replace("{count}", count)));
        }
    }

    private static class GUIListener implements Listener {

        @EventHandler(priority = EventPriority.LOWEST)
        public void onInventoryClick(InventoryClickEvent evt) {
            if (!(evt.getWhoClicked() instanceof Player)) {
                return;
            }
            if (!(evt.getInventory().getHolder() instanceof ClaimInterface)) {
                return;
            }

            Player player = (Player) evt.getWhoClicked();
            ClaimInterface gui = ACTIVE_GUIS.get(player.getUniqueId());
            if (gui == null) {
                // 找不到实例也一律禁止
                evt.setCancelled(true);
                return;
            }
            gui.handleClick(evt);
        }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onInventoryDrag(InventoryDragEvent evt) {
            if (!(evt.getInventory().getHolder() instanceof ClaimInterface)) {
                return;
            }
            evt.setCancelled(true);
        }

        @EventHandler
        public void onInventoryClose(InventoryCloseEvent evt) {
            if (!(evt.getInventory().getHolder() instanceof ClaimInterface)) {
                return;
            }
            if (!(evt.getPlayer() instanceof Player)) {
                return;
            }

            Player player = (Player) evt.getPlayer();
            UUID uuid = player.getUniqueId();
            ClaimInterface gui = ACTIVE_GUIS.get(uuid);

            if (gui != null) {
                ClaimInterface holder = (ClaimInterface) evt.getInventory().getHolder();
                if (holder.getSerial().equals(gui.getSerial())) {
                    ACTIVE_GUIS.remove(uuid);
                    gui.handleClose(false);
                }
            }
        }

        @EventHandler
        public void onPlayerQuit(PlayerQuitEvent evt) {
            ClaimInterface gui = ACTIVE_GUIS.remove(evt.getPlayer().getUniqueId());
            if (gui != null) {
                gui.handleClose(true);
            }
        }
    }
}
