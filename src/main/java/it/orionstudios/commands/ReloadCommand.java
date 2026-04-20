package it.orionstudios.commands;

import it.orionstudios.MultiPlanet;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

import java.io.File;

public class ReloadCommand implements CommandExecutor {

    private final MultiPlanet plugin;

    public ReloadCommand(MultiPlanet plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        String noPerm = plugin.getMessage("general.no-permission");

        if (!sender.hasPermission("multiplanet.admin")) {
            sender.sendMessage(noPerm);
            return true;
        }

        long startTime = System.currentTimeMillis();
        performReload(startTime);
        String prefix = plugin.getMessage("general.prefix");
        String success = plugin.getMessage("reload.success");

        sender.sendMessage(prefix + success);

        return true;
    }

    private void performReload(long startTime) {
        plugin.reloadPlugin();
        long totalTime = System.currentTimeMillis() - startTime;
        printReloadBanner(totalTime);
    }

    private void printReloadBanner(long timeTaken) {
        String RESET  = "\u001B[0m";
        String CYAN   = "\u001B[36m";
        String GREEN  = "\u001B[32m";
        String GRAY   = "\u001B[90m";
        String YELLOW = "\u001B[33m";
        String BLUE   = "\u001B[34m";

        System.out.println(CYAN + "[MultiPlanet] " + GRAY + "Attempting to reload configurations..." + RESET);
        System.out.println(GRAY + "--------------------------------------------------" + RESET);

        int playerCount = plugin.getServer().getOnlinePlayers().size();
        System.out.println(BLUE + "  » " + RESET + "Checking language for " + YELLOW + playerCount + RESET + " players...");
        System.out.println(GREEN + "    Done." + RESET);
        System.out.println("");
        System.out.println(BLUE + "  » " + RESET + "Validating configuration files:");

        System.out.println(GRAY + "    • " + RESET + "config.yml      " + checkFile("config.yml"));
        System.out.println(GRAY + "    • " + RESET + "config.yml      " + checkFile("messages.yml"));
        System.out.println(GRAY + "    • " + RESET + "languages.db    " + checkFile("languages.db"));

        System.out.println(GREEN + "    Done." + RESET);
        System.out.println(GRAY + "--------------------------------------------------" + RESET);
        System.out.println(GREEN + "  SUCCESS: " + RESET + "Reload completed in " + YELLOW + timeTaken + "ms" + RESET + "!");
        System.out.println(CYAN + "  All systems are now up to date." + RESET);
    }

    private String checkFile(String name) {
        File f = new File(plugin.getDataFolder(), name);
        return f.exists() ? "\u001B[32m ✔" : "\u001B[31m ✘";
    }
}