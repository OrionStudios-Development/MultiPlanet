package it.orionstudios.listeners;

import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.guis.LanguageGui;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

public class LangDetector implements Listener {

    private final MultiPlanet plugin;
    private final DatabaseManager database;
    private final LanguageGui langGui;

    public LangDetector(MultiPlanet plugin, DatabaseManager database, LanguageGui langGui) {
        this.plugin = plugin;
        this.database = database;
        this.langGui = langGui;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();

        if (database.hasLanguageSet(player.getUniqueId())) {
            return;
        }

        String clientLocale = player.getLocale();
        String detectedLanguage = mapClientLocale(clientLocale);

        if (detectedLanguage != null) {
            database.updatePlayerLanguage(player.getUniqueId(), detectedLanguage);
            player.sendMessage(plugin.getMessage("general.prefix") + plugin.getMessage("general.auto-language").replace("%language%", detectedLanguage));
        } else {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    langGui.open(player);
                    player.sendMessage(plugin.getMessage("general.prefix") + plugin.getMessage("general.choose-lang"));
                }
            }, 20L);
        }
    }

    /**
     * Mappa i codici locale di Minecraft nelle lingue supportate dal plugin.
     */
    private String mapClientLocale(String locale) {
        if (locale == null) return null;

        String lowerLocale = locale.toLowerCase();

        if (lowerLocale.startsWith("it")) {
            return "Italiano";
        } else if (lowerLocale.startsWith("en")) {
            return "Inglese";
        } else if (lowerLocale.startsWith("es")) {
            return "Spagnolo";
        }

        return null; // Lingua non supportata (es. fr, de, ru)
    }
}