package it.orionstudios.placeholders;

import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.translations.TranslationManager;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class MultiPlanetExpansion extends PlaceholderExpansion {

    private final MultiPlanet plugin;
    private final TranslationManager translationManager;
    private final DatabaseManager database;

    public MultiPlanetExpansion(MultiPlanet plugin, TranslationManager translationManager, DatabaseManager dbManager) {
        this.plugin = plugin;
        this.translationManager = translationManager;
        this.database = dbManager;
    }

    @Override
    public @NotNull String getIdentifier() { return "multiplanet"; }
    @Override
    public @NotNull String getAuthor() { return "MultiPlanet"; }
    @Override
    public @NotNull String getVersion() { return "1.1.0"; } // Incrementata versione
    @Override
    public boolean persist() { return true; }

    @Override
    public String onPlaceholderRequest(Player player, @NotNull String params) {
        if (player == null) return "";

        // 1. Messaggi tradotti: %multiplanet_msg_ID%
        if (params.startsWith("msg_")) {
            String id = params.replace("msg_", "");
            String targetLang = database.getPlayerLanguage(player.getUniqueId());
            return translationManager.getTranslatedMessage(id, targetLang);
        }

        // 2. Lingua di chi guarda (il player del placeholder): %multiplanet_viewer_language%
        if (params.equals("viewer_language")) {
            return database.getPlayerLanguage(player.getUniqueId()).toUpperCase();
        }

        // 3. Lingua di chi invia: %multiplanet_sender_language%
        // Nota: Questo funziona bene se usato in contesti dove PAPI sa chi è il sender (es. Chat)
        if (params.equals("sender_language")) {
            return database.getPlayerLanguage(player.getUniqueId()).toUpperCase();
        }

        // 4. Lingua più usata nel server: %multiplanet_most_used_language%
        if (params.equals("most_used_language")) {
            return database.getMostUsedLanguage().toUpperCase();
        }

        // 5. Percentuali o conteggi per lingua: %multiplanet_language_it% etc.
        if (params.equals("language_it")) {
            return String.valueOf(database.getLanguageCount("it"));
        }
        if (params.equals("language_en")) {
            return String.valueOf(database.getLanguageCount("en"));
        }
        if (params.equals("language_es")) {
            return String.valueOf(database.getLanguageCount("es"));
        }

        return null;
    }
}