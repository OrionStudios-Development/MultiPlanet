package it.orionstudios.listeners;

import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.guis.LanguageGui;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLocaleChangeEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.UUID;

/**
 * Detects the client language on join and keeps the language cache in step with the online
 * players. Every database access happens off the server thread.
 */
public class LangDetector implements Listener {

    private final MultiPlanet plugin;
    private final DatabaseManager database;
    private final LanguageGui langGui;

    public LangDetector(MultiPlanet plugin, DatabaseManager database, LanguageGui langGui) {
        this.plugin = plugin;
        this.database = database;
        this.langGui = langGui;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        String clientLocale = player.getLocale();

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            if (database.hasLanguageSet(uuid)) {
                // warms the RAM cache so the packet threads never need the database
                database.preload(uuid);
                return;
            }

            String detected = mapClientLocale(clientLocale);

            if (detected != null) {
                database.updatePlayerLanguage(uuid, detected);
                sendDetected(uuid, detected);
                return;
            }

            if (!plugin.isEnabled()) return;

            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                Player online = Bukkit.getPlayer(uuid);
                if (online == null || !online.isOnline()) return;
                langGui.open(online);
                online.sendMessage(plugin.getMessage("general.prefix") + plugin.getMessage("general.choose-lang"));
            }, 20L);
        });
    }

    /** The client can send its language after the join packet, so a late change is handled too. */
    @EventHandler
    public void onLocaleChange(PlayerLocaleChangeEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        String detected = mapClientLocale(event.locale().toString());
        if (detected == null) return;

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            if (database.hasLanguageSet(uuid)) return;
            database.updatePlayerLanguage(uuid, detected);
            sendDetected(uuid, detected);
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        // without this the language cache kept every UUID seen since the last restart
        database.forget(event.getPlayer().getUniqueId());
    }

    private void sendDetected(UUID uuid, String language) {
        if (!plugin.isEnabled()) return;

        Bukkit.getScheduler().runTask(plugin, () -> {
            Player online = Bukkit.getPlayer(uuid);
            if (online == null || !online.isOnline()) return;
            online.sendMessage(plugin.getMessage("general.prefix")
                    + plugin.getMessage("general.auto-language").replace("%language%", language));
        });
    }

    private String mapClientLocale(String locale) {
        if (plugin.getLanguages() == null) return null;
        return plugin.getLanguages().fromClientLocale(locale);
    }
}
