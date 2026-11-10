package it.orionstudios.utils;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.orionstudios.MultiPlanet;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.logging.Level;
public class CheckUpdates implements Listener {

    private final MultiPlanet plugin;
    private final String CURRENT_VERSION = "1.0.0";
    private final String MODRINTH_SLUG = "multiplanet";

    private String latestAvailableVersion = null;

    public CheckUpdates(MultiPlanet plugin) {
        this.plugin = plugin;
    }
    public void startCheck() {
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                HttpClient client = HttpClient.newHttpClient();

                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create("https://api.modrinth.com/v2/project/" + MODRINTH_SLUG + "/version"))
                        .header("User-Agent", "OrionStudios/MultiPlanet/" + CURRENT_VERSION + " (contact@orionstudios.it)")
                        .GET()
                        .build();

                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

                if (response.statusCode() == 200) {
                    JsonArray versions = JsonParser.parseString(response.body()).getAsJsonArray();

                    if (versions.size() > 0) {
                        JsonObject latestVersionObj = versions.get(0).getAsJsonObject();
                        String latestVersion = latestVersionObj.get("version_number").getAsString();

                        if (!CURRENT_VERSION.equalsIgnoreCase(latestVersion)) {
                            this.latestAvailableVersion = latestVersion;
                            plugin.getServer().getScheduler().runTask(plugin, () -> {
                                plugin.getServer().getPluginManager().registerEvents(this, plugin);
                            });
                        } else {
                            plugin.getLogger().info("MultiPlanet is updated! (" + CURRENT_VERSION + ").");
                        }
                    }
                } else {
                    plugin.getLogger().warning("Impossible to connect with Modrinth API. Status: " + response.statusCode());
                }
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Thread Error: " + e.getMessage());
            }
        });
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (latestAvailableVersion == null) return;

        Player player = event.getPlayer();
        if (player.isOp() || player.hasPermission("multiplanet.admin")) {
            player.sendMessage(" ");
            player.sendMessage("§8§m--- §b§lᴍᴜʟᴛɪᴘʟᴀɴᴇᴛ ᴜᴘᴅᴀᴛᴇ §8§m---");
            player.sendMessage("§7 A new stable version of the plugin has been released.");
            player.sendMessage(" ");
            player.sendMessage(" §f• Current Version:  §c" + CURRENT_VERSION);
            player.sendMessage(" §f• Latest Version:   §a" + latestAvailableVersion);
            player.sendMessage(" ");
            try {
                net.kyori.adventure.text.Component message = net.kyori.adventure.text.Component.text("  §b§l[CLICK HERE] §7to download the update on §fModrinth§7.")
                        .clickEvent(net.kyori.adventure.text.event.ClickEvent.openUrl("https://modrinth.com/plugin/" + MODRINTH_SLUG))
                        .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(net.kyori.adventure.text.Component.text("§dOpen the official Modrinth page")));
                player.sendMessage(message);
            } catch (Throwable e) {
                player.sendMessage("  §dWeb Link: §bhttps://modrinth.com/plugin/" + MODRINTH_SLUG);
            }

            player.sendMessage("§8§m------------------------------------------------");
            player.sendMessage(" ");
        }
    }
}
