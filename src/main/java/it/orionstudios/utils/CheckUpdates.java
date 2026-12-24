package it.orionstudios.utils;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.orionstudios.MultiPlanet;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.logging.Level;

public class CheckUpdates implements Listener {

    private static final String MODRINTH_SLUG = "multiplanet";
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('&')
            .hexColors()
            .build();

    private final MultiPlanet plugin;
    private final String currentVersion;

    private volatile String latestAvailableVersion;
    private volatile boolean listenerRegistered;

    public CheckUpdates(MultiPlanet plugin) {
        this.plugin = plugin;
        this.currentVersion = plugin.getPluginMeta().getVersion();
    }

    public void startCheck() {
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(5))
                        .build();

                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create("https://api.modrinth.com/v2/project/" + MODRINTH_SLUG + "/version"))
                        .header("User-Agent", "OrionStudios/MultiPlanet/" + currentVersion + " (contact@orionstudios.it)")
                        .timeout(Duration.ofSeconds(10))
                        .GET()
                        .build();

                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

                if (response.statusCode() != 200) {
                    plugin.getLogger().warning("Unable to reach the Modrinth API. Status: " + response.statusCode());
                    return;
                }

                JsonArray versions = JsonParser.parseString(response.body()).getAsJsonArray();
                if (versions.isEmpty()) return;

                JsonObject latest = versions.get(0).getAsJsonObject();
                String latestVersion = latest.get("version_number").getAsString();

                if (compareVersions(latestVersion, currentVersion) <= 0) {
                    plugin.getLogger().info("MultiPlanet is up to date (" + currentVersion + ").");
                    return;
                }

                this.latestAvailableVersion = latestVersion;

                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (listenerRegistered || !plugin.isEnabled()) return;
                    plugin.getServer().getPluginManager().registerEvents(this, plugin);
                    listenerRegistered = true;
                    plugin.getLogger().info("A new MultiPlanet version is available: " + latestVersion);
                });
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Update check failed: " + e.getMessage());
            }
        });
    }

    /** Numeric, dot separated comparison; a suffix such as -beta ranks below the plain release. */
    static int compareVersions(String left, String right) {
        String[] leftParts = core(left).split("\\.");
        String[] rightParts = core(right).split("\\.");
        int length = Math.max(leftParts.length, rightParts.length);

        for (int i = 0; i < length; i++) {
            int a = numberAt(leftParts, i);
            int b = numberAt(rightParts, i);
            if (a != b) return Integer.compare(a, b);
        }

        boolean leftPre = left.contains("-");
        boolean rightPre = right.contains("-");
        if (leftPre == rightPre) return 0;
        return leftPre ? -1 : 1;
    }

    private static String core(String version) {
        if (version == null) return "0";
        String trimmed = version.trim();
        int dash = trimmed.indexOf('-');
        return dash > 0 ? trimmed.substring(0, dash) : trimmed;
    }

    private static int numberAt(String[] parts, int index) {
        if (index >= parts.length) return 0;
        String digits = parts[index].replaceAll("\\D", "");
        if (digits.isEmpty()) return 0;
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        String latest = latestAvailableVersion;
        if (latest == null) return;

        Player player = event.getPlayer();
        if (!player.isOp() && !player.hasPermission("multiplanet.admin")) return;

        String url = "https://modrinth.com/plugin/" + MODRINTH_SLUG;

        player.sendMessage(Component.empty());
        player.sendMessage(legacy("&8&m--- &b&lᴍᴜʟᴛɪᴘʟᴀɴᴇᴛ ᴜᴘᴅᴀᴛᴇ &8&m---"));
        player.sendMessage(legacy("&7 A new stable version of the plugin has been released."));
        player.sendMessage(Component.empty());
        player.sendMessage(legacy(" &f• Current Version:  &c" + currentVersion));
        player.sendMessage(legacy(" &f• Latest Version:   &a" + latest));
        player.sendMessage(Component.empty());
        player.sendMessage(legacy("  &b&l[CLICK HERE] &7to download the update on &fModrinth&7.")
                .clickEvent(ClickEvent.openUrl(url))
                .hoverEvent(HoverEvent.showText(legacy("&dOpen the official Modrinth page"))));
        player.sendMessage(legacy("&8&m------------------------------------------------"));
        player.sendMessage(Component.empty());
    }

    /** Adventure does not interpret colour codes inside Component.text, they must be parsed. */
    private static Component legacy(String text) {
        return LEGACY.deserialize(text);
    }
}
