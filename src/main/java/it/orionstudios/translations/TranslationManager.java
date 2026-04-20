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
        if (data == null) return "---";

        if (data.sourceLang.equalsIgnoreCase(targetLang)) {
            return data.text;
        }

        try {
            return plugin.getTranslationEngine().translate(data.sourceLang, targetLang, data.text);
        } catch (Exception e) {
            return data.text;
        }
    }

    private record MessageData(String text, String sourceLang) {}
}