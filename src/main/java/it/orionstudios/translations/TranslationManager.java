package it.orionstudios.translations;

import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class TranslationManager {
    private final MultiPlanet plugin;
    private final Map<String, MessageData> activeMessages = new ConcurrentHashMap<>();
    private DatabaseManager database;

    public TranslationManager(MultiPlanet plugin, DatabaseManager dbManager) {
        this.plugin = plugin;
        this.database = dbManager;
    }

    public String addMessage(String text, String sourceLang) {
        String id = String.valueOf(text.hashCode() + System.currentTimeMillis());
        activeMessages.put(id, new MessageData(text, sourceLang));
        return id;
    }

    public String getTranslatedMessage(String id, String targetLang) {
        MessageData data = activeMessages.get(id);
        if (data == null) {
            plugin.logDebug("MANAGER: ID Messaggio " + id + " non trovato in memoria!");
            return "---";
        }

        if (data.sourceLang.equalsIgnoreCase(targetLang)) {
            return data.text;
        }

        plugin.logDebug("MANAGER: Richiesta traduzione per ID " + id + " in " + targetLang);

        java.util.concurrent.CompletableFuture<String> future =
                plugin.getTranslationEngine().translate(data.sourceLang, targetLang, data.text);

        try {
            return future.get(800, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            plugin.logDebug("MANAGER: Timeout/Errore traduzione ID " + id + ": " + e.getMessage());
            return data.text;
        }
    }

    private record MessageData(String text, String sourceLang) {}
}