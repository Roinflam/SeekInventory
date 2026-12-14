package com.flameforge.seekinventory.command;

import com.flameforge.seekinventory.SeekInventory;
import com.flameforge.seekinventory.curios.CuriosHandler;
import com.flameforge.seekinventory.curios.CuriosSupport;
import com.flameforge.seekinventory.gui.CuriosHistoryInterface;
import com.flameforge.seekinventory.gui.OfflineEndInterface;
import com.flameforge.seekinventory.gui.OfflineInterface;
import com.flameforge.seekinventory.gui.OnlineCuriosInterface;
import com.flameforge.seekinventory.gui.OnlineEndInterface;
import com.flameforge.seekinventory.util.PlayerDataFiles;
import de.tr7zw.nbtapi.*;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import pers.tany.yukinoaapi.interfacepart.scheduler.IScheduler;
import com.flameforge.seekinventory.config.DataManager;
import com.flameforge.seekinventory.gui.OnlineInterface;
import pers.tany.yukinoaapi.interfacepart.inventory.IInventory;
import pers.tany.yukinoaapi.interfacepart.inventory.IInventoryItem;
import pers.tany.yukinoaapi.interfacepart.item.IItem;
import pers.tany.yukinoaapi.interfacepart.jsonText.IBungee;
import pers.tany.yukinoaapi.interfacepart.other.IString;
import pers.tany.yukinoaapi.interfacepart.player.IPlayer;
import pers.tany.yukinoaapi.interfacepart.serializer.ISerializer;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * @author Tany天炎
 */
public class Commands implements CommandExecutor {

    private final SeekInventory plugin;

    private final DataManager dataManager;

    private final SimpleDateFormat dateFormat;

    public Commands(SeekInventory plugin) {
        this.plugin = plugin;
        this.dataManager = plugin.getDataManager();
        this.dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        IScheduler.runAsync(plugin, new Runnable() {
            @Override
            public void run() {
                handleCommand(sender, args);
            }
        });
        return true;
    }

    private void handleCommand(CommandSender sender, String[] args) {
        if (sender instanceof ConsoleCommandSender) {
            if (args.length == 0) {
                sendHelp(sender);
                return;
            }
            switch (args[0].toLowerCase()) {
                case "help":
                    sendHelp(sender);
                    return;
                case "reload":
                    handleReload(sender);
                    return;
                default:
                    sender.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.console-only")));
                    return;
            }
        }

        Player player = (Player) sender;

        if (args.length == 0) {
            sendHelp(sender);
            return;
        }

        switch (args[0].toLowerCase()) {
            case "help":
                sendHelp(sender);
                break;

            case "reload":
                handleReload(sender);
                break;

            case "end":
                handleEnd(player, args);
                break;

            case "inv":
                handleInv(player, args);
                break;

            case "check":
                handleCheck(player);
                break;

            case "checkid":
                handleCheckId(player);
                break;

            case "delete":
                handleDelete(player);
                break;

            case "timeinv":
                handleTimeInv(player, args);
                break;

            case "timeend":
                handleTimeEnd(player, args);
                break;

            case "curios":
                handleCurios(player, args);
                break;

            case "timecurios":
                handleTimeCurios(player, args);
                break;

            case "openinv":
                handleOpenInv(player, args);
                break;

            case "openend":
                handleOpenEnd(player, args);
                break;

            case "opencurios":
                handleOpenCurios(player, args);
                break;

            case "save":
                handleSave(player);
                break;

            default:
                sendHelp(sender);
                break;
        }
    }

    private void sendHelp(CommandSender sender) {
        List<String> helpMessages = plugin.getLanguageManager().getMessageList("command.help");
        helpMessages.forEach(msg -> sender.sendMessage(IString.color(msg)));

        if (CuriosSupport.isAvailable()) {
            List<String> curiosHelp = plugin.getLanguageManager().getMessageList("command.help-curios");
            curiosHelp.forEach(msg -> sender.sendMessage(IString.color(msg)));
        }
    }

    private void handleReload(CommandSender sender) {
        if (!sender.isOp()) {
            sender.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-permission")));
            return;
        }

        try {
            plugin.getLanguageManager().loadLanguage();
            plugin.getConfigManager().loadConfig();
            sender.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.reload-success")));
        } catch (Exception e) {
            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("error", e.getMessage());
            sender.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.reload-failed", placeholders)));
            plugin.sendError("重载异常: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private void handleEnd(Player player, String[] args) {
        if (!player.hasPermission("si.open")) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-permission")));
            return;
        }

        if (args.length == 1) {
            OnlineEndInterface onlineEndInterface = new OnlineEndInterface(player, player, plugin);
            IInventory.openInventory(onlineEndInterface, player);
            return;
        }

        if (args.length == 2) {
            String targetName = args[1];
            if (IPlayer.hasOnlinePlayer(targetName)) {
                OnlineEndInterface onlineEndInterface = new OnlineEndInterface(player, Bukkit.getPlayer(targetName), plugin);
                IInventory.openInventory(onlineEndInterface, player);
            } else if (IPlayer.hasOfflinePlayer(targetName)) {
                OfflineEndInterface offlineEndInterface = new OfflineEndInterface(player, Bukkit.getOfflinePlayer(targetName), plugin);
                offlineEndInterface.open();
            } else {
                player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.player-not-found", "player", targetName)));
            }
        }
    }

    private void handleCurios(Player player, String[] args) {
        if (!player.hasPermission("si.open")) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-permission")));
            return;
        }
        if (!CuriosSupport.isAvailable() || !CuriosHandler.isInitialized()) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.curios-not-available")));
            return;
        }

        Player target;
        if (args.length < 2) {
            target = player;
        } else {
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                String key = IPlayer.hasOfflinePlayer(args[1]) ? "command.curios-offline" : "command.player-not-found";
                player.sendMessage(IString.color(plugin.getLanguageManager().getMessage(key, "player", args[1])));
                return;
            }
        }

        // /seek 整体在异步线程分发，Curios capability 只能在主线程读写
        final Player finalTarget = target;
        IScheduler.runAtEntity(plugin, player, () -> {
            if (!player.isOnline() || !finalTarget.isOnline()) {
                return;
            }
            try {
                OnlineCuriosInterface gui = new OnlineCuriosInterface(player, finalTarget, plugin);
                player.openInventory(gui.getInventory());
            } catch (IllegalStateException e) {
                plugin.sendError(e.getMessage());
                player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("gui.curios-read-failed")));
            }
        });
    }

    private void handleInv(Player player, String[] args) {
        if (!player.hasPermission("si.open")) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-permission")));
            return;
        }

        if (args.length < 2) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.inv-usage")));
            return;
        }

        String targetName = args[1];
        if (targetName.equals(player.getName())) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.cannot-open-self")));
            return;
        }

        if (IPlayer.hasOnlinePlayer(targetName)) {
            OnlineInterface onlineInterface = new OnlineInterface(player, Bukkit.getPlayer(targetName), plugin);
            IInventory.openInventory(onlineInterface, player);
        } else if (IPlayer.hasOfflinePlayer(targetName)) {
            OfflineInterface offlineInterface = new OfflineInterface(player, Bukkit.getOfflinePlayer(targetName), plugin);
            offlineInterface.open();
        } else {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.player-not-found", "player", targetName)));
        }
    }

    private void handleCheck(Player player) {
        if (!player.hasPermission("si.check")) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-permission")));
            return;
        }

        if (IItem.isEmptyHand(player)) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.empty-hand")));
            return;
        }

        ItemStack itemStack = player.getInventory().getItemInHand();
        player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.searching")));

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (IInventoryItem.hasAmount(p.getInventory(), itemStack) > 0) {
                player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.found-online-inv", "player", p.getName())));
                Bukkit.getConsoleSender().sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.found-online-inv", "player", p.getName())));
            }
            if (IInventoryItem.hasAmount(p.getEnderChest(), itemStack) > 0) {
                player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.found-online-end", "player", p.getName())));
                Bukkit.getConsoleSender().sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.found-online-end", "player", p.getName())));
            }
        }

        for (OfflinePlayer p : IPlayer.getOfflinePlayers()) {
            searchOfflinePlayer(player, p, itemStack, true);
        }

        player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.search-complete")));
    }

    private void handleCheckId(Player player) {
        if (!player.isOp() && !player.hasPermission("si.check")) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-permission")));
            return;
        }

        if (IItem.isEmptyHand(player)) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.empty-hand")));
            return;
        }

        ItemStack itemStack = player.getInventory().getItemInHand();
        player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.searching")));

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getInventory().contains(itemStack.getType())) {
                player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.found-online-inv", "player", p.getName())));
                Bukkit.getConsoleSender().sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.found-online-inv", "player", p.getName())));
            }
            if (p.getEnderChest().contains(itemStack.getType())) {
                player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.found-online-end", "player", p.getName())));
                Bukkit.getConsoleSender().sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.found-online-end", "player", p.getName())));
            }
        }

        for (OfflinePlayer p : IPlayer.getOfflinePlayers()) {
            searchOfflinePlayer(player, p, itemStack, false);
        }

        player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.search-complete")));
    }

    private void searchOfflinePlayer(Player player, OfflinePlayer offlinePlayer, ItemStack itemStack, boolean exactMatch) {
        File playerData = PlayerDataFiles.file(offlinePlayer.getUniqueId());
        if (!playerData.isFile()) {
            return;
        }

        try {
            NBTFile nbtFile = new NBTFile(playerData);

            List<NBTCompound> invItems = new ArrayList<>();
            for (NBTCompound nbtCompound : nbtFile.getCompoundList("Inventory")) {
                invItems.add(nbtCompound);
            }
            if (PlayerDataFiles.usesEquipmentCompound(nbtFile) && nbtFile.hasKey("equipment")) {
                NBTCompound equipment = nbtFile.getCompound("equipment");
                for (String key : PlayerDataFiles.EQUIPMENT_KEYS) {
                    if (equipment.hasKey(key)) {
                        invItems.add(equipment.getCompound(key));
                    }
                }
            }

            for (NBTCompound nbtCompound : invItems) {
                ItemStack foundItem = readOfflineItem(nbtCompound, offlinePlayer, false);
                if (foundItem == null) {
                    continue;
                }
                boolean matches = exactMatch ? foundItem.isSimilar(itemStack) : foundItem.getType().equals(itemStack.getType());
                if (matches) {
                    player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.found-offline-inv", "player", offlinePlayer.getName())));
                    break;
                }
            }

            for (NBTCompound nbtCompound : nbtFile.getCompoundList("EnderItems")) {
                ItemStack foundItem = readOfflineItem(nbtCompound, offlinePlayer, true);
                if (foundItem == null) {
                    continue;
                }
                boolean matches = exactMatch ? foundItem.isSimilar(itemStack) : foundItem.getType().equals(itemStack.getType());
                if (matches) {
                    player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.found-offline-end", "player", offlinePlayer.getName())));
                    break;
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void handleDelete(Player player) {
        if (!player.isOp()) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-permission")));
            return;
        }

        if (IItem.isEmptyHand(player)) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.empty-hand")));
            return;
        }

        ItemStack itemStack = player.getInventory().getItemInHand();
        player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.deleting")));

        // 命令在异步线程里跑，在线玩家的背包要回到他自己的线程上改
        for (Player p : Bukkit.getOnlinePlayers()) {
            IScheduler.runAtEntity(plugin, p, () -> deleteOnlinePlayerItem(player, p, itemStack));
        }

        for (OfflinePlayer p : IPlayer.getOfflinePlayers()) {
            deleteOfflinePlayerItem(player, p, itemStack);
        }

        player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.delete-complete")));
    }

    private void deleteOnlinePlayerItem(Player player, Player p, ItemStack itemStack) {
        int invRemoved = removeSimilar(p.getInventory(), itemStack);
        if (invRemoved > 0) {
            String msg = IString.color(deletedMessage("command.deleted-online-inv", p.getName(), invRemoved));
            player.sendMessage(msg);
            Bukkit.getConsoleSender().sendMessage(msg);
        }
        int endRemoved = removeSimilar(p.getEnderChest(), itemStack);
        if (endRemoved > 0) {
            String msg = IString.color(deletedMessage("command.deleted-online-end", p.getName(), endRemoved));
            player.sendMessage(msg);
            Bukkit.getConsoleSender().sendMessage(msg);
        }
    }

    private void deleteOfflinePlayerItem(Player player, OfflinePlayer offlinePlayer, ItemStack itemStack) {
        // 在线玩家上面已经删过，这里再写他的存档会被他下线时的保存盖掉
        if (offlinePlayer.isOnline()) {
            return;
        }
        // 开着的离线界面关闭时会整份写回，这里删掉的会被写回来
        if (OfflineInterface.isEditing(offlinePlayer.getUniqueId()) || OfflineEndInterface.isEditing(offlinePlayer.getUniqueId())) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage(
                    "offline.editing-skip-delete", "player", offlinePlayer.getName())));
            return;
        }
        File playerData = PlayerDataFiles.file(offlinePlayer.getUniqueId());
        if (!playerData.isFile()) {
            return;
        }

        int[] removed = new int[2];
        try {
            // 只删条目、不写新物品，旧版本格式的存档也能删，剩下的物品进服时照常由服务端转换
            PlayerDataFiles.edit(playerData, nbtFile -> {
                removed[0] = removeSimilar(nbtFile.getCompoundList("Inventory"), itemStack, offlinePlayer, false);
                if (PlayerDataFiles.usesEquipmentCompound(nbtFile) && nbtFile.hasKey("equipment")) {
                    NBTCompound equipment = nbtFile.getCompound("equipment");
                    for (String key : PlayerDataFiles.EQUIPMENT_KEYS) {
                        if (!equipment.hasKey(key)) {
                            continue;
                        }
                        ItemStack item = readOfflineItem(equipment.getCompound(key), offlinePlayer, false);
                        if (item != null && item.isSimilar(itemStack)) {
                            removed[0] += item.getAmount();
                            equipment.removeKey(key);
                        }
                    }
                }
                removed[1] = removeSimilar(nbtFile.getCompoundList("EnderItems"), itemStack, offlinePlayer, true);
                return removed[0] > 0 || removed[1] > 0;
            });
        } catch (Exception ignored) {
            return;
        }
        if (removed[0] > 0) {
            player.sendMessage(IString.color(deletedMessage("command.deleted-offline-inv", offlinePlayer.getName(), removed[0])));
        }
        if (removed[1] > 0) {
            player.sendMessage(IString.color(deletedMessage("command.deleted-offline-end", offlinePlayer.getName(), removed[1])));
        }
    }

    private String deletedMessage(String key, String playerName, int amount) {
        Map<String, String> ph = new HashMap<>();
        ph.put("player", playerName);
        ph.put("amount", String.valueOf(amount));
        return plugin.getLanguageManager().getMessage(key, ph);
    }

    // Inventory.remove(ItemStack) 要数量也相同才删，这里逐格按 isSimilar 清，返回删掉的总数
    private static int removeSimilar(Inventory inventory, ItemStack itemStack) {
        int removed = 0;
        ItemStack[] contents = inventory.getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (!IItem.isEmpty(item) && item.isSimilar(itemStack)) {
                removed += item.getAmount();
                inventory.setItem(i, null);
            }
        }
        return removed;
    }

    private int removeSimilar(NBTCompoundList list, ItemStack itemStack, OfflinePlayer owner, boolean ender) {
        int removed = 0;
        // 倒着删，下标不会错位
        for (int i = list.size() - 1; i >= 0; i--) {
            ItemStack item = readOfflineItem(list.get(i), owner, ender);
            if (item != null && item.isSimilar(itemStack)) {
                removed += item.getAmount();
                list.remove(i);
            }
        }
        return removed;
    }

    // 读不出来的物品（多半是卸掉的模组物品）跳过并在后台记一条，不影响同一份数据里的其他物品
    private ItemStack readOfflineItem(NBTCompound compound, OfflinePlayer owner, boolean ender) {
        try {
            return NBTItem.convertNBTtoItem(compound);
        } catch (Exception e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("player", String.valueOf(owner.getName()));
            ph.put("error", String.valueOf(e));
            plugin.sendWarning(plugin.getLanguageManager().getMessage(
                    ender ? "offline.enderchest-item-unreadable" : "offline.inventory-item-unreadable", ph));
            return null;
        }
    }

    private void handleTimeInv(Player player, String[] args) {
        if (!player.isOp()) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-permission")));
            return;
        }

        if (args.length < 2) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.timeinv-usage")));
            return;
        }

        String targetName = args[1];
        int page = parsePageArg(args, 2, player);
        if (page < 0) return;

        displaySnapshotList(player, targetName, DataManager.TYPE_INVENTORY, page);
    }

    private void handleTimeEnd(Player player, String[] args) {
        if (!player.isOp()) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-permission")));
            return;
        }

        if (args.length < 2) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.timeend-usage")));
            return;
        }

        String targetName = args[1];
        int page = parsePageArg(args, 2, player);
        if (page < 0) return;

        displaySnapshotList(player, targetName, DataManager.TYPE_ENDERCHEST, page);
    }

    private void handleTimeCurios(Player player, String[] args) {
        if (!player.isOp()) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-permission")));
            return;
        }

        if (!CuriosSupport.isAvailable()) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.curios-not-available")));
            return;
        }

        if (args.length < 2) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.timecurios-usage")));
            return;
        }

        String targetName = args[1];
        int page = parsePageArg(args, 2, player);
        if (page < 0) return;

        displaySnapshotList(player, targetName, DataManager.TYPE_CURIOS, page);
    }

    private int parsePageArg(String[] args, int argIndex, Player player) {
        int page = 1;
        if (args.length > argIndex) {
            try {
                page = Integer.parseInt(args[argIndex]);
                if (page < 1) throw new NumberFormatException();
            } catch (NumberFormatException e) {
                player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.invalid-page")));
                return -1;
            }
        }
        return page;
    }

    private void displaySnapshotList(Player player, String playerName, String type, int page) {
        LinkedHashMap<Long, String> snapshots = dataManager.getSnapshots(playerName, type);

        if (snapshots.isEmpty()) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-snapshots")));
            return;
        }

        int pageSize = plugin.getConfigManager().getPageSize();
        int totalPages = (int) Math.ceil((double) snapshots.size() / pageSize);

        if (page > totalPages) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.invalid-page-number")));
            return;
        }

        String typeDisplay;
        String commandType;
        if (type.equals(DataManager.TYPE_INVENTORY)) {
            typeDisplay = plugin.getLanguageManager().getMessage("snapshot.type-inventory");
            commandType = "openinv";
        } else if (type.equals(DataManager.TYPE_ENDERCHEST)) {
            typeDisplay = plugin.getLanguageManager().getMessage("snapshot.type-enderchest");
            commandType = "openend";
        } else {
            typeDisplay = plugin.getLanguageManager().getMessage("snapshot.type-curios");
            commandType = "opencurios";
        }

        Map<String, String> headerPlaceholders = new HashMap<>();
        headerPlaceholders.put("player", playerName);
        headerPlaceholders.put("type", typeDisplay);
        headerPlaceholders.put("page", String.valueOf(page));
        headerPlaceholders.put("total", String.valueOf(totalPages));
        player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.snapshot-header", headerPlaceholders)));

        List<Map.Entry<Long, String>> snapshotList = new ArrayList<>(snapshots.entrySet());
        int startIndex = (page - 1) * pageSize;
        int endIndex = Math.min(startIndex + pageSize, snapshotList.size());

        for (int i = startIndex; i < endIndex; i++) {
            Map.Entry<Long, String> entry = snapshotList.get(i);
            long timestamp = entry.getKey();
            String timeStr = dateFormat.format(new Date(timestamp * 1000));

            int recordNumber = snapshotList.size() - i;

            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("number", String.valueOf(recordNumber));
            placeholders.put("time", timeStr);

            String message = plugin.getLanguageManager().getMessage("command.snapshot-item", placeholders);
            String hover = plugin.getLanguageManager().getMessage("command.snapshot-hover");
            String command = "/seekinventory " + commandType + " " + playerName + " " + i;

            IBungee.sendPartShowCommandMessage(player, message, hover, "§7§l「" + hover + "」", "§a" + hover, command, true);
        }

        if (totalPages > 1) {
            sendPageButtons(player, playerName, type, page, totalPages);
        }
    }

    private void sendPageButtons(Player player, String playerName, String type, int currentPage, int totalPages) {
        String commandType;
        if (type.equals(DataManager.TYPE_INVENTORY)) {
            commandType = "timeinv";
        } else if (type.equals(DataManager.TYPE_ENDERCHEST)) {
            commandType = "timeend";
        } else {
            commandType = "timecurios";
        }

        String leftButton = plugin.getLanguageManager().getMessage("snapshot.button-prev");
        String separator = plugin.getLanguageManager().getMessage("snapshot.button-separator");
        String rightButton = plugin.getLanguageManager().getMessage("snapshot.button-next");

        String leftHover = plugin.getLanguageManager().getMessage("snapshot.hover-prev");
        String rightHover = plugin.getLanguageManager().getMessage("snapshot.hover-next");

        StringBuilder fullMessage = new StringBuilder();

        if (currentPage > 1) {
            fullMessage.append(leftButton);
        } else {
            String disabledLeft = plugin.getLanguageManager().getMessage("snapshot.button-prev-disabled");
            fullMessage.append(disabledLeft);
        }

        fullMessage.append(separator);

        if (currentPage < totalPages) {
            fullMessage.append(rightButton);
        } else {
            String disabledRight = plugin.getLanguageManager().getMessage("snapshot.button-next-disabled");
            fullMessage.append(disabledRight);
        }

        String message = fullMessage.toString();

        if (currentPage == 1 && currentPage == totalPages) {
            player.sendMessage(IString.color(message));
            return;
        }

        String tempMessage = message;

        if (currentPage > 1) {
            String prevCommand = "/seekinventory " + commandType + " " + playerName + " " + (currentPage - 1);
            IBungee.sendPartShowCommandMessage(player, tempMessage, leftButton, leftButton, leftHover, prevCommand, true);
            tempMessage = tempMessage.replace(leftButton, "");
        }

        if (currentPage < totalPages) {
            String nextCommand = "/seekinventory " + commandType + " " + playerName + " " + (currentPage + 1);
            if (currentPage <= 1) {
                IBungee.sendPartShowCommandMessage(player, message, rightButton, rightButton, rightHover, nextCommand, true);
            }
        }
    }

    private void handleOpenInv(Player player, String[] args) {
        if (!player.isOp()) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-permission")));
            return;
        }

        if (args.length < 3) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.openinv-usage")));
            return;
        }

        String targetName = args[1];
        int index = parseIndexArg(args[2], player);
        if (index < 0) return;

        openHistorySnapshot(player, targetName, DataManager.TYPE_INVENTORY, index);
    }

    private void handleOpenEnd(Player player, String[] args) {
        if (!player.isOp()) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-permission")));
            return;
        }

        if (args.length < 3) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.openend-usage")));
            return;
        }

        String targetName = args[1];
        int index = parseIndexArg(args[2], player);
        if (index < 0) return;

        openHistorySnapshot(player, targetName, DataManager.TYPE_ENDERCHEST, index);
    }

    private void handleOpenCurios(Player player, String[] args) {
        if (!player.isOp()) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-permission")));
            return;
        }

        if (!CuriosSupport.isAvailable()) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.curios-not-available")));
            return;
        }

        if (args.length < 3) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.opencurios-usage")));
            return;
        }

        String targetName = args[1];
        int index = parseIndexArg(args[2], player);
        if (index < 0) return;

        openCuriosHistorySnapshot(player, targetName, index);
    }

    private int parseIndexArg(String arg, Player player) {
        try {
            int index = Integer.parseInt(arg);
            if (index < 0) throw new NumberFormatException();
            return index;
        } catch (NumberFormatException e) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.invalid-index")));
            return -1;
        }
    }

    private void openHistorySnapshot(Player player, String playerName, String type, int index) {
        String snapshotData = dataManager.getSnapshot(playerName, type, index);

        if (snapshotData == null) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.snapshot-not-found")));
            return;
        }

        try {
            int size = type.equals(DataManager.TYPE_INVENTORY) ? 45 : 27;
            String titleKey = type.equals(DataManager.TYPE_INVENTORY) ? "gui.history-inventory-title" : "gui.history-enderchest-title";

            Map<String, String> placeholders = new HashMap<>();
            placeholders.put("player", playerName);
            String title = plugin.getLanguageManager().getMessage(titleKey, placeholders);

            Inventory inventory = Bukkit.createInventory(null, size, IString.color(title));
            ISerializer.deserializerInventory(inventory, snapshotData);
            IInventory.openInventory(inventory, player);

        } catch (Exception e) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.snapshot-open-failed")));
            plugin.sendError("打开快照失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private void openCuriosHistorySnapshot(Player player, String playerName, int index) {
        String snapshotData = dataManager.getSnapshot(playerName, DataManager.TYPE_CURIOS, index);

        if (snapshotData == null) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.snapshot-not-found")));
            return;
        }

        try {
            List<ItemStack> items = new ArrayList<>();

            if (snapshotData.contains(SeekInventory.CURIOS_BATCH_SEPARATOR)) {
                String[] batches = snapshotData.split("\\|\\|\\|");
                for (String batchData : batches) {
                    if (batchData.isEmpty()) {
                        continue;
                    }
                    Inventory tempInventory = Bukkit.createInventory(null, 54);
                    ISerializer.deserializerInventory(tempInventory, batchData);

                    for (int i = 0; i < 54; i++) {
                        ItemStack item = tempInventory.getItem(i);
                        if (!IItem.isEmpty(item)) {
                            items.add(item);
                        }
                    }
                }
            } else {
                // 旧版单批格式
                Inventory tempInventory = Bukkit.createInventory(null, 54);
                ISerializer.deserializerInventory(tempInventory, snapshotData);

                for (int i = 0; i < 54; i++) {
                    ItemStack item = tempInventory.getItem(i);
                    if (!IItem.isEmpty(item)) {
                        items.add(item);
                    }
                }
            }

            if (items.isEmpty()) {
                player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.curios-snapshot-empty")));
                return;
            }

            CuriosHistoryInterface gui = new CuriosHistoryInterface(player, items, playerName, plugin);
            IInventory.openInventory(gui, player);

        } catch (Exception e) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.snapshot-open-failed")));
            plugin.sendError("打开饰品栏快照失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private void handleSave(Player player) {
        if (!player.isOp()) {
            player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.no-permission")));
            return;
        }

        plugin.savePlayerSnapshot(player);
        player.sendMessage(IString.color(plugin.getLanguageManager().getMessage("command.manual-save-success")));
    }
}