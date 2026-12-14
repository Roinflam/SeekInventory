package com.flameforge.seekinventory.command;

import com.flameforge.seekinventory.SeekInventory;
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
public class SeekTabComplete implements TabCompleter {

    private final SeekInventory plugin;

    private static final List<String> BASE_COMMANDS = Arrays.asList(
            "help", "inv", "end", "check", "checkid", "delete",
            "timeinv", "timeend",
            "openinv", "openend",
            "save", "reload"
    );

    private static final List<String> CURIOS_COMMANDS = Arrays.asList(
            "curios", "timecurios", "opencurios"
    );

    public SeekTabComplete(SeekInventory plugin) {
        this.plugin = plugin;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> completions = new ArrayList<>();

        if (args.length == 1) {
            List<String> mainCommands = new ArrayList<>(BASE_COMMANDS);
            if (CuriosSupport.isAvailable()) {
                mainCommands.addAll(CURIOS_COMMANDS);
            }
            completions.addAll(filterMatches(mainCommands, args[0]));
        } else if (args.length == 2) {
            String subCommand = args[0].toLowerCase();
            switch (subCommand) {
                case "inv":
                case "end":
                case "timeinv":
                case "timeend":
                case "openinv":
                case "openend":
                    completions.addAll(filterMatches(getPlayerNames(), args[1]));
                    break;
                case "curios":
                case "timecurios":
                case "opencurios":
                    if (CuriosSupport.isAvailable()) {
                        completions.addAll(filterMatches(getPlayerNames(), args[1]));
                    }
                    break;
            }
        } else if (args.length == 3) {
            String subCommand = args[0].toLowerCase();
            switch (subCommand) {
                case "timeinv":
                case "timeend":
                    completions.addAll(Arrays.asList("1", "2", "3", "5", "10"));
                    break;
                case "openinv":
                case "openend":
                    completions.addAll(Arrays.asList("0", "1", "2", "3", "4", "5"));
                    break;
                case "timecurios":
                    if (CuriosSupport.isAvailable()) {
                        completions.addAll(Arrays.asList("1", "2", "3", "5", "10"));
                    }
                    break;
                case "opencurios":
                    if (CuriosSupport.isAvailable()) {
                        completions.addAll(Arrays.asList("0", "1", "2", "3", "4", "5"));
                    }
                    break;
            }
        }

        return completions;
    }

    private List<String> getPlayerNames() {
        List<String> playerNames = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            playerNames.add(player.getName());
        }
        return playerNames;
    }

    private List<String> filterMatches(List<String> options, String input) {
        String lowerInput = input.toLowerCase();
        return options.stream()
                .filter(option -> option.toLowerCase().startsWith(lowerInput))
                .collect(Collectors.toList());
    }
}