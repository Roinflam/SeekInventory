package com.flameforge.seekinventory.command;

import com.flameforge.seekinventory.util.VersionCompat;
import com.flameforge.seekinventory.SeekInventory;
import com.flameforge.seekinventory.claim.ClaimGrant;
import com.flameforge.seekinventory.claim.ClaimLog;
import com.flameforge.seekinventory.claim.ClaimManager;
import com.flameforge.seekinventory.config.DataManager;
import com.flameforge.seekinventory.curios.CuriosSupport;
import com.flameforge.seekinventory.gui.ClaimMenuInterface;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pers.tany.yukinoaapi.interfacepart.scheduler.IScheduler;
import com.flameforge.seekinventory.util.Tasks;
import pers.tany.yukinoaapi.interfacepart.jsonText.IBungee;
import pers.tany.yukinoaapi.interfacepart.other.IString;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * @author Tany天炎
 */
public class ClaimCommands implements CommandExecutor {

    private final SeekInventory plugin;

    // SimpleDateFormat 不是线程安全的，只在主线程用
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");

    public static final String PERMISSION_CLAIM = "si.claim";

    public static final String PERMISSION_GRANT = "si.claim.grant";

    public static final String PERMISSION_LOG = "si.claim.log";

    // 防误输入超大数值
    private static final int MAX_GRANT_COUNT = 1000;

    // 1 年
    private static final int MAX_GRANT_HOURS = 8760;

    public ClaimCommands(SeekInventory plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "info":
                handleMyGrants(sender);
                break;
            case "list":
                handleList(sender, args);
                break;
            case "open":
                handleOpen(sender, args);
                break;
            case "grant":
                handleGrant(sender, args);
                break;
            case "revoke":
                handleRevoke(sender, args);
                break;
            case "query":
                handleQuery(sender, args);
                break;
            case "log":
                handleLog(sender, args);
                break;
            default:
                sendHelp(sender);
                break;
        }
        return true;
    }

    private void handleMyGrants(CommandSender sender) {
        if (!(sender instanceof Player)) {
            send(sender, "claim.player-only");
            return;
        }
        if (!sender.hasPermission(PERMISSION_CLAIM)) {
            send(sender, "claim.no-permission");
            return;
        }

        Player player = (Player) sender;
        List<ClaimGrant> list = plugin.getClaimManager().getUsableGrants(player.getName());

        if (list.isEmpty()) {
            send(sender, "claim.my-grants-empty");
            return;
        }

        send(sender, "claim.my-grants-header");
        for (ClaimGrant grant : list) {
            Map<String, String> ph = new HashMap<>();
            ph.put("type", plugin.getClaimReporter().getTypeDisplay(grant.getGrantType()));
            ph.put("remaining", String.valueOf(grant.getRemaining()));
            ph.put("total", String.valueOf(grant.getTotal()));
            ph.put("expire", dateFormat.format(new Date(grant.getExpireAt() * 1000L)));
            ph.put("left", formatDuration(grant.getRemainingSeconds()));
            ph.put("command", "/seekclaim list " + shortType(grant.getGrantType()));
            sender.sendMessage(IString.color(
                    plugin.getLanguageManager().getMessage("claim.my-grants-item", ph)));
        }
        send(sender, "claim.my-grants-tip");
        ClaimMenuInterface.sendOpenButton(plugin, player, list.get(0).getGrantType());
    }

    private void handleList(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            send(sender, "claim.player-only");
            return;
        }
        if (!sender.hasPermission(PERMISSION_CLAIM)) {
            send(sender, "claim.no-permission");
            return;
        }
        if (args.length < 2) {
            send(sender, "claim.list-usage");
            return;
        }

        final Player player = (Player) sender;
        final String type = parseType(args[1]);
        if (type == null) {
            send(sender, "claim.invalid-type");
            return;
        }

        if (plugin.getClaimManager().getUsableGrant(player.getName(), type) == null) {
            sendGrantMissing(player, type);
            return;
        }

        final int page = parsePositiveInt(args, 2, 1);
        if (page < 1) {
            send(sender, "claim.invalid-page");
            return;
        }

        IScheduler.runAsync(plugin, new Runnable() {
            @Override
            public void run() {
                final List<ClaimManager.SnapshotEntry> snapshots =
                        plugin.getClaimManager().listSnapshots(player.getName(), type);

                IScheduler.runAtEntity(plugin, player, new Runnable() {
                    @Override
                    public void run() {
                        if (!player.isOnline()) {
                            return;
                        }
                        renderSnapshotList(player, type, snapshots, page);
                    }
                });
            }
        });
    }

    private void renderSnapshotList(Player player, String type,
                                    List<ClaimManager.SnapshotEntry> snapshots, int page) {
        if (snapshots.isEmpty()) {
            send(player, "claim.list-empty");
            return;
        }

        int pageSize = plugin.getConfigManager().getPageSize();
        int totalPages = Math.max(1, (int) Math.ceil((double) snapshots.size() / pageSize));
        if (page > totalPages) {
            send(player, "claim.invalid-page-number");
            return;
        }

        ClaimGrant grant = plugin.getClaimManager().getUsableGrant(player.getName(), type);

        Map<String, String> header = new HashMap<>();
        header.put("type", plugin.getClaimReporter().getTypeDisplay(type));
        header.put("page", String.valueOf(page));
        header.put("total", String.valueOf(totalPages));
        header.put("remaining", grant == null ? "0" : String.valueOf(grant.getRemaining()));
        player.sendMessage(IString.color(
                plugin.getLanguageManager().getMessage("claim.list-header", header)));

        int start = (page - 1) * pageSize;
        int end = Math.min(start + pageSize, snapshots.size());
        String hover = plugin.getLanguageManager().getMessage("claim.list-hover");

        for (int i = start; i < end; i++) {
            ClaimManager.SnapshotEntry entry = snapshots.get(i);

            Map<String, String> ph = new HashMap<>();
            ph.put("number", String.valueOf(snapshots.size() - i));
            ph.put("time", dateFormat.format(new Date(entry.getCreatedAt() * 1000L)));

            String message = plugin.getLanguageManager().getMessage("claim.list-item", ph);
            String command = "/seekclaim open " + shortType(type) + " " + entry.getId();

            IBungee.sendPartShowCommandMessage(player, message, hover,
                    "§7§l「" + hover + "」", "§a" + hover, command, true);
        }

        if (totalPages > 1) {
            Map<String, String> ph = new HashMap<>();
            ph.put("type", shortType(type));
            ph.put("prev", String.valueOf(Math.max(1, page - 1)));
            ph.put("next", String.valueOf(Math.min(totalPages, page + 1)));
            player.sendMessage(IString.color(
                    plugin.getLanguageManager().getMessage("claim.list-page-tip", ph)));
        }
    }

    private void handleOpen(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            send(sender, "claim.player-only");
            return;
        }
        if (!sender.hasPermission(PERMISSION_CLAIM)) {
            send(sender, "claim.no-permission");
            return;
        }

        final Player player = (Player) sender;

        if (args.length < 3) {
            String type = null;
            if (args.length == 2) {
                type = parseType(args[1]);
                if (type == null) {
                    send(sender, "claim.invalid-type");
                    return;
                }
                if (plugin.getClaimManager().getUsableGrant(player.getName(), type) == null) {
                    sendGrantMissing(player, type);
                    return;
                }
            }
            ClaimMenuInterface.open(plugin, player, type, 0);
            return;
        }

        final String type = parseType(args[1]);
        if (type == null) {
            send(sender, "claim.invalid-type");
            return;
        }

        if (plugin.getClaimManager().getUsableGrant(player.getName(), type) == null) {
            sendGrantMissing(player, type);
            return;
        }

        final long snapshotId;
        try {
            snapshotId = Long.parseLong(args[2]);
            if (snapshotId <= 0L) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException e) {
            send(sender, "claim.invalid-snapshot-id");
            return;
        }

        ClaimMenuInterface.openSnapshot(plugin, player, type, snapshotId, false, 0);
    }

    private void handleGrant(final CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_GRANT)) {
            send(sender, "claim.no-permission");
            return;
        }
        if (args.length < 4) {
            send(sender, "claim.grant-usage");
            return;
        }

        final String rawName = args[1];
        if (!isValidPlayerName(rawName)) {
            send(sender, "claim.invalid-player-name");
            return;
        }

        final boolean grantAll = "all".equalsIgnoreCase(args[2]);
        final List<String> types = new ArrayList<>();
        if (grantAll) {
            for (String t : ClaimManager.allTypes()) {
                if (DataManager.TYPE_CURIOS.equals(t) && !CuriosSupport.isAvailable()) {
                    continue;
                }
                types.add(t);
            }
        } else {
            String type = parseType(args[2]);
            if (type == null) {
                send(sender, "claim.invalid-type");
                return;
            }
            if (DataManager.TYPE_CURIOS.equals(type) && !CuriosSupport.isAvailable()) {
                send(sender, "command.curios-not-available");
                return;
            }
            types.add(type);
        }

        final int count;
        try {
            count = Integer.parseInt(args[3]);
            if (count < 1 || count > MAX_GRANT_COUNT) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException e) {
            Map<String, String> ph = new HashMap<>();
            ph.put("max", String.valueOf(MAX_GRANT_COUNT));
            sender.sendMessage(IString.color(
                    plugin.getLanguageManager().getMessage("claim.invalid-count", ph)));
            return;
        }

        int parsedHours = plugin.getConfigManager().getClaimDefaultHours();
        if (args.length > 4) {
            try {
                parsedHours = Integer.parseInt(args[4]);
                if (parsedHours < 1 || parsedHours > MAX_GRANT_HOURS) {
                    throw new NumberFormatException();
                }
            } catch (NumberFormatException e) {
                Map<String, String> ph = new HashMap<>();
                ph.put("max", String.valueOf(MAX_GRANT_HOURS));
                sender.sendMessage(IString.color(
                        plugin.getLanguageManager().getMessage("claim.invalid-hours", ph)));
                return;
            }
        }
        final int hours = parsedHours;
        final String granter = sender.getName();

        IScheduler.runAsync(plugin, new Runnable() {
            @Override
            public void run() {
                String canonical = rawName;
                Player online = Bukkit.getPlayerExact(rawName);
                if (online != null) {
                    canonical = online.getName();
                } else {
                    OfflinePlayer offline = Bukkit.getOfflinePlayer(rawName);
                    if (offline != null && offline.getName() != null) {
                        canonical = offline.getName();
                    }
                }
                final String finalName = canonical;

                // 没有这一类快照的话授权毫无意义，多半是名字输错了
                final List<ClaimGrant> granted = new ArrayList<>();
                final List<String> noSnapshot = new ArrayList<>();
                boolean failed = false;
                for (String type : types) {
                    if (plugin.getClaimManager().listSnapshots(canonical, type).isEmpty()) {
                        noSnapshot.add(type);
                        continue;
                    }
                    ClaimGrant grant = plugin.getClaimManager().grant(canonical, type, count, hours, granter);
                    if (grant == null) {
                        failed = true;
                    } else {
                        granted.add(grant);
                    }
                }
                final boolean anyFailed = failed;

                runSync(sender, new Runnable() {
                    @Override
                    public void run() {
                        reportGrant(sender, finalName, granted, noSnapshot, anyFailed, count, hours, grantAll);
                    }
                });
            }
        });
    }

    private void reportGrant(CommandSender sender, String playerName, List<ClaimGrant> granted,
                             List<String> noSnapshot, boolean failed, int count, int hours, boolean grantAll) {
        if (failed) {
            send(sender, "claim.grant-failed");
        }

        for (String type : noSnapshot) {
            Map<String, String> ph = new HashMap<>();
            ph.put("player", playerName);
            ph.put("type", plugin.getClaimReporter().getTypeDisplay(type));
            sender.sendMessage(IString.color(plugin.getLanguageManager().getMessage(
                    grantAll ? "claim.grant-all-skip" : "claim.no-snapshot-for-type", ph)));
        }

        if (granted.isEmpty()) {
            return;
        }

        for (ClaimGrant grant : granted) {
            Map<String, String> ph = new HashMap<>();
            ph.put("player", playerName);
            ph.put("type", plugin.getClaimReporter().getTypeDisplay(grant.getGrantType()));
            ph.put("count", String.valueOf(count));
            ph.put("remaining", String.valueOf(grant.getRemaining()));
            ph.put("hours", String.valueOf(hours));
            ph.put("expire", dateFormat.format(new Date(grant.getExpireAt() * 1000L)));
            sender.sendMessage(IString.color(
                    plugin.getLanguageManager().getMessage("claim.grant-success", ph)));
        }

        Player target = Bukkit.getPlayerExact(playerName);
        if (target == null) {
            send(sender, "claim.grant-target-offline");
            return;
        }

        Tasks.atEntityNow(plugin, target, () -> {
            for (ClaimGrant grant : granted) {
                Map<String, String> ph = new HashMap<>();
                ph.put("type", plugin.getClaimReporter().getTypeDisplay(grant.getGrantType()));
                ph.put("count", String.valueOf(count));
                ph.put("remaining", String.valueOf(grant.getRemaining()));
                ph.put("expire", dateFormat.format(new Date(grant.getExpireAt() * 1000L)));
                target.sendMessage(IString.color(
                        plugin.getLanguageManager().getMessage("claim.grant-notify-line", ph)));
            }
            for (String line : plugin.getLanguageManager().getMessageList("claim.grant-notify-guide")) {
                target.sendMessage(IString.color(line));
            }

            String firstType = granted.get(0).getGrantType();
            ClaimMenuInterface.sendOpenButton(plugin, target, firstType);
            VersionCompat.sendTitle(target, IString.color(plugin.getLanguageManager().getMessage("claim.grant-title")),
                    IString.color(plugin.getLanguageManager().getMessage("claim.grant-subtitle")), 10, 60, 20);

            if (plugin.getConfigManager().isClaimAutoOpenOnGrant() && ClaimMenuInterface.isIdle(target)) {
                ClaimMenuInterface.open(plugin, target, firstType, 0);
            }
        });
    }

    private void handleRevoke(final CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_GRANT)) {
            send(sender, "claim.no-permission");
            return;
        }
        if (args.length < 2) {
            send(sender, "claim.revoke-usage");
            return;
        }

        final String rawName = args[1];
        if (!isValidPlayerName(rawName)) {
            send(sender, "claim.invalid-player-name");
            return;
        }

        final String type;
        if (args.length > 2) {
            type = parseType(args[2]);
            if (type == null) {
                send(sender, "claim.invalid-type");
                return;
            }
        } else {
            type = null;
        }

        IScheduler.runAsync(plugin, new Runnable() {
            @Override
            public void run() {
                final int deleted = plugin.getClaimManager().revoke(rawName, type);

                runSync(sender, new Runnable() {
                    @Override
                    public void run() {
                        Map<String, String> ph = new HashMap<>();
                        ph.put("player", rawName);
                        ph.put("count", String.valueOf(deleted));
                        String key = deleted > 0 ? "claim.revoke-success" : "claim.revoke-none";
                        sender.sendMessage(IString.color(
                                plugin.getLanguageManager().getMessage(key, ph)));
                    }
                });
            }
        });
    }

    private void handleQuery(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_GRANT)) {
            send(sender, "claim.no-permission");
            return;
        }

        List<ClaimGrant> list;
        if (args.length > 1) {
            if (!isValidPlayerName(args[1])) {
                send(sender, "claim.invalid-player-name");
                return;
            }
            list = plugin.getClaimManager().getUsableGrants(args[1]);
        } else {
            list = plugin.getClaimManager().getAllUsableGrants();
        }

        if (list.isEmpty()) {
            send(sender, "claim.query-empty");
            return;
        }

        Map<String, String> header = new HashMap<>();
        header.put("count", String.valueOf(list.size()));
        sender.sendMessage(IString.color(
                plugin.getLanguageManager().getMessage("claim.query-header", header)));

        for (ClaimGrant grant : list) {
            Map<String, String> ph = new HashMap<>();
            ph.put("player", grant.getPlayerName());
            ph.put("type", plugin.getClaimReporter().getTypeDisplay(grant.getGrantType()));
            ph.put("remaining", String.valueOf(grant.getRemaining()));
            ph.put("total", String.valueOf(grant.getTotal()));
            ph.put("granter", grant.getGranter());
            ph.put("expire", dateFormat.format(new Date(grant.getExpireAt() * 1000L)));
            ph.put("left", formatDuration(grant.getRemainingSeconds()));
            sender.sendMessage(IString.color(
                    plugin.getLanguageManager().getMessage("claim.query-item", ph)));
        }
    }

    private void handleLog(final CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_LOG)) {
            send(sender, "claim.no-permission");
            return;
        }

        final String playerName;
        int argOffset = 1;
        if (args.length > 1 && !isNumeric(args[1])) {
            if (!isValidPlayerName(args[1])) {
                send(sender, "claim.invalid-player-name");
                return;
            }
            playerName = args[1];
            argOffset = 2;
        } else {
            playerName = null;
        }

        final int page = parsePositiveInt(args, argOffset, 1);
        if (page < 1) {
            send(sender, "claim.invalid-page");
            return;
        }

        final int pageSize = plugin.getConfigManager().getPageSize();

        IScheduler.runAsync(plugin, new Runnable() {
            @Override
            public void run() {
                final int total = plugin.getClaimManager().countLogs(playerName);
                final List<ClaimLog> logs = plugin.getClaimManager().getLogs(playerName, page, pageSize);

                runSync(sender, new Runnable() {
                    @Override
                    public void run() {
                        if (logs.isEmpty()) {
                            send(sender, "claim.log-empty");
                            return;
                        }

                        int totalPages = Math.max(1, (int) Math.ceil((double) total / pageSize));

                        Map<String, String> header = new HashMap<>();
                        header.put("player", playerName == null
                                ? plugin.getLanguageManager().getMessage("claim.log-all-players")
                                : playerName);
                        header.put("page", String.valueOf(page));
                        header.put("total", String.valueOf(totalPages));
                        sender.sendMessage(IString.color(
                                plugin.getLanguageManager().getMessage("claim.log-header", header)));

                        for (ClaimLog log : logs) {
                            Map<String, String> ph = new HashMap<>();
                            ph.put("player", log.getPlayerName());
                            ph.put("type", plugin.getClaimReporter().getTypeDisplay(log.getGrantType()));
                            ph.put("time", dateFormat.format(new Date(log.getClaimedAt() * 1000L)));
                            ph.put("snapshot", dateFormat.format(new Date(log.getSnapshotTime() * 1000L)));
                            ph.put("count", String.valueOf(log.getItemCount()));
                            ph.put("items", log.getItemSummary());
                            ph.put("remaining", String.valueOf(log.getRemainingAfter()));
                            sender.sendMessage(IString.color(
                                    plugin.getLanguageManager().getMessage("claim.log-item", ph)));
                        }
                    }
                });
            }
        });
    }

    private void sendHelp(CommandSender sender) {
        for (String line : plugin.getLanguageManager().getMessageList("claim.help")) {
            sender.sendMessage(IString.color(line));
        }
        if (sender instanceof Player
                && !plugin.getClaimManager().getUsableGrants(sender.getName()).isEmpty()) {
            ClaimMenuInterface.sendOpenButton(plugin, (Player) sender, null);
        }
        if (sender.hasPermission(PERMISSION_GRANT) || sender.hasPermission(PERMISSION_LOG)) {
            for (String line : plugin.getLanguageManager().getMessageList("claim.help-admin")) {
                sender.sendMessage(IString.color(line));
            }
        }
    }

    private void sendGrantMissing(Player player, String type) {
        ClaimGrant grant = plugin.getClaimManager().getGrant(player.getName(), type);
        if (grant == null) {
            send(player, "claim.no-grant");
        } else if (grant.isExpired()) {
            send(player, "claim.grant-expired");
        } else {
            send(player, "claim.grant-exhausted");
        }
    }

    private String parseType(String input) {
        if (input == null) {
            return null;
        }
        String lower = input.toLowerCase();
        if ("inv".equals(lower) || "inventory".equals(lower)) {
            return DataManager.TYPE_INVENTORY;
        }
        if ("end".equals(lower) || "enderchest".equals(lower) || "ender".equals(lower)) {
            return DataManager.TYPE_ENDERCHEST;
        }
        if ("curios".equals(lower) || "curio".equals(lower)) {
            return DataManager.TYPE_CURIOS;
        }
        return null;
    }

    private String shortType(String type) {
        if (DataManager.TYPE_INVENTORY.equals(type)) {
            return "inv";
        }
        if (DataManager.TYPE_ENDERCHEST.equals(type)) {
            return "end";
        }
        return "curios";
    }

    private boolean isValidPlayerName(String name) {
        if (name == null || name.isEmpty() || name.length() > 16) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isWhitespace(c) || c == '\'' || c == '"' || c == ';' || c == '%') {
                return false;
            }
        }
        return true;
    }

    private boolean isNumeric(String input) {
        if (input == null || input.isEmpty()) {
            return false;
        }
        for (int i = 0; i < input.length(); i++) {
            if (!Character.isDigit(input.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private int parsePositiveInt(String[] args, int index, int defaultValue) {
        if (args.length <= index) {
            return defaultValue;
        }
        try {
            int value = Integer.parseInt(args[index]);
            return value >= 1 ? value : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private String formatDuration(long seconds) {
        long hours = seconds / 3600L;
        long minutes = (seconds % 3600L) / 60L;
        Map<String, String> ph = new HashMap<>();
        ph.put("hours", String.valueOf(hours));
        ph.put("minutes", String.valueOf(minutes));
        return plugin.getLanguageManager().getMessage("claim.duration-format", ph);
    }

    private void send(CommandSender sender, String path) {
        sender.sendMessage(IString.color(plugin.getLanguageManager().getMessage(path)));
    }

    private void runSync(CommandSender sender, Runnable runnable) {
        if (sender instanceof Player) {
            IScheduler.runAtEntity(plugin, (Player) sender, runnable);
        } else {
            IScheduler.runGlobal(plugin, runnable);
        }
    }
}
