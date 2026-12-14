package com.flameforge.seekinventory.command;

import com.flameforge.seekinventory.SeekInventory;
import com.flameforge.seekinventory.claim.ClaimGrant;
import com.flameforge.seekinventory.config.DataManager;
import com.flameforge.seekinventory.curios.CuriosSupport;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * @author Tany天炎
 */
public class ClaimTabComplete implements TabCompleter {

    private final SeekInventory plugin;

    private static final List<String> PLAYER_COMMANDS = Arrays.asList("info", "list", "open");

    private static final List<String> GRANT_COMMANDS = Arrays.asList("grant", "revoke", "query");

    private static final List<String> LOG_COMMANDS = Arrays.asList("log");

    private static final List<String> BASE_TYPES = Arrays.asList("inv", "end");

    private static final String CURIOS_TYPE = "curios";

    public ClaimTabComplete(SeekInventory plugin) {
        this.plugin = plugin;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> completions = new ArrayList<>();

        if (args.length == 1) {
            List<String> subs = new ArrayList<>();
            if (sender.hasPermission(ClaimCommands.PERMISSION_CLAIM)) {
                subs.addAll(PLAYER_COMMANDS);
            }
            if (sender.hasPermission(ClaimCommands.PERMISSION_GRANT)) {
                subs.addAll(GRANT_COMMANDS);
            }
            if (sender.hasPermission(ClaimCommands.PERMISSION_LOG)) {
                subs.addAll(LOG_COMMANDS);
            }
            completions.addAll(filter(subs, args[0]));
            return completions;
        }

        String sub = args[0].toLowerCase();

        if (args.length == 2) {
            switch (sub) {
                case "list":
                case "open":
                    completions.addAll(filter(getOwnedTypes(sender), args[1]));
                    break;
                case "grant":
                case "revoke":
                case "query":
                case "log":
                    if (hasAdminPermission(sender, sub)) {
                        completions.addAll(filter(getOnlinePlayerNames(), args[1]));
                    }
                    break;
                default:
                    break;
            }
            return completions;
        }

        if (args.length == 3) {
            switch (sub) {
                case "list":
                    completions.addAll(Arrays.asList("1", "2", "3"));
                    break;
                case "grant":
                case "revoke":
                    if (sender.hasPermission(ClaimCommands.PERMISSION_GRANT)) {
                        List<String> types = getAllTypes();
                        if ("grant".equals(sub)) {
                            types.add("all");
                        }
                        completions.addAll(filter(types, args[2]));
                    }
                    break;
                case "log":
                    if (sender.hasPermission(ClaimCommands.PERMISSION_LOG)) {
                        completions.addAll(Arrays.asList("1", "2", "3"));
                    }
                    break;
                default:
                    break;
            }
            return completions;
        }

        if (args.length == 4 && "grant".equals(sub)
                && sender.hasPermission(ClaimCommands.PERMISSION_GRANT)) {
            completions.addAll(Arrays.asList("1", "2", "3", "5", "10"));
            return completions;
        }

        if (args.length == 5 && "grant".equals(sub)
                && sender.hasPermission(ClaimCommands.PERMISSION_GRANT)) {
            completions.addAll(Arrays.asList("12", "24", "48", "72"));
        }

        return completions;
    }

    private boolean hasAdminPermission(CommandSender sender, String sub) {
        if ("log".equals(sub)) {
            return sender.hasPermission(ClaimCommands.PERMISSION_LOG);
        }
        return sender.hasPermission(ClaimCommands.PERMISSION_GRANT);
    }

    private List<String> getAllTypes() {
        List<String> types = new ArrayList<>(BASE_TYPES);
        if (CuriosSupport.isAvailable()) {
            types.add(CURIOS_TYPE);
        }
        return types;
    }

    private List<String> getOwnedTypes(CommandSender sender) {
        List<String> types = new ArrayList<>();
        if (!(sender instanceof Player)) {
            return types;
        }
        Player player = (Player) sender;
        for (ClaimGrant grant : plugin.getClaimManager().getUsableGrants(player.getName())) {
            String grantType = grant.getGrantType();
            if (DataManager.TYPE_INVENTORY.equals(grantType)) {
                types.add("inv");
            } else if (DataManager.TYPE_ENDERCHEST.equals(grantType)) {
                types.add("end");
            } else if (DataManager.TYPE_CURIOS.equals(grantType)) {
                types.add(CURIOS_TYPE);
            }
        }
        return types;
    }

    private List<String> getOnlinePlayerNames() {
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        return names;
    }

    private List<String> filter(List<String> options, String input) {
        String lower = input.toLowerCase();
        return options.stream()
                .filter(option -> option.toLowerCase().startsWith(lower))
                .collect(Collectors.toList());
    }
}
