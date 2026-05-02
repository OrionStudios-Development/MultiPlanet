package it.orionstudios.commands;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.orionstudios.MultiPlanet;
import it.orionstudios.guis.ConfirmGui;
import it.orionstudios.guis.LanguageGui;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.util.StringUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public class LanguageCommand implements CommandExecutor, TabCompleter {

    private final MultiPlanet plugin;

    public LanguageCommand(MultiPlanet plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
                performReload(sender);
            }
            return true;
        }

        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!player.hasPermission("multiplanet.admin")) {
                player.sendMessage(plugin.getMessage("general.no-permission"));
                return true;
            }
            performReload(sender);
            return true;
        }

        if (args.length > 0 && args[0].equalsIgnoreCase("stats")) {
            if (!player.hasPermission("multiplanet.admin")) {
                player.sendMessage(plugin.getMessage("general.no-permission"));
                return true;
            }
            uploadStats(player);
            return true;
        }

        if (args.length > 0) {
            String lang = args[0].toLowerCase();
            if (lang.equals("it") || lang.equals("en") || lang.equals("es")) {
                new ConfirmGui(plugin, lang).open(player);
                plugin.getAnalyticsManager().logJoin(player.getName(), lang, false);
                return true;
            }
        }

        new LanguageGui(plugin, plugin.getDatabaseManager()).open(player);
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        List<String> completions = new ArrayList<>();
        if (args.length == 1) {
            List<String> options = new ArrayList<>(Arrays.asList("it", "en", "es"));
            if (sender.hasPermission("multiplanet.admin")) {
                options.add("reload");
                options.add("stats");
            }
            StringUtil.copyPartialMatches(args[0], options, completions);
        }
        return completions;
    }

    private void uploadStats(Player player) {
        player.sendMessage(plugin.getMessage("general.prefix") + "§7Syncing Analytics...");
        Map<String, Object> data = plugin.getAnalyticsManager().collect();
        String json = new com.google.gson.Gson().toJson(data);

        java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
        java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create("http://api.orionstudios.it:3000/api/report"))
                .header("Content-Type", "application/json")
                .header("x-vip-key", "v189y5u60j")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(json))
                .build();

        client.sendAsync(request, java.net.http.HttpResponse.BodyHandlers.ofString())
                .thenAccept(res -> {
                    if (res.statusCode() == 200) {
                        // Leggiamo il Public ID generato dalla VPS
                        JsonObject responseObj = JsonParser.parseString(res.body()).getAsJsonObject();
                        String publicId = responseObj.get("yourPublicId").getAsString();

                        player.sendMessage("§a§lSUCCESS, §7Your session is ready!");
                        player.sendMessage("§3§nhttps://stats.orionstudios.it/stats/?s=" + publicId);
                    } else {
                        player.sendMessage("§c§lERRORE! §7Codice VPS: " + res.statusCode());
                    }
                })
                .exceptionally(ex -> {
                    player.sendMessage("§c§lERRORE! §7Connessione fallita.");
                    plugin.getAnalyticsManager().logError("MP-HTTP-500", ex.getMessage());
                    return null;
                });
    }

    private void performReload(CommandSender sender) {
        plugin.reloadPlugin();
        sender.sendMessage(plugin.getMessage("general.prefix") + plugin.getMessage("reload.success"));
    }
}