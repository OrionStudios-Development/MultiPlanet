package it.orionstudios.translations.cache;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import it.orionstudios.MultiPlanet;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class TranslationCacheL3 {
    private final MultiPlanet plugin;
    private final File file;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private Map<String, Map<Integer, String>> diskCache = new ConcurrentHashMap<>();
    private final boolean enabled;

    public TranslationCacheL3(MultiPlanet plugin) {
        this.plugin = plugin;
        this.enabled = plugin.getConfig().getBoolean("cache.enabled", true);

        // Crea il percorso: plugins/MultiPlanet/cache/translations_l3.json
        File cacheFolder = new File(plugin.getDataFolder(), "cache");
        if (!cacheFolder.exists()) cacheFolder.mkdirs();

        this.file = new File(cacheFolder, "translations_l3.json");

        if (enabled) {
            load();
        }
    }

    public void save(String langPair, int hash, String translated) {
        if (!enabled) return;
        diskCache.computeIfAbsent(langPair, k -> new ConcurrentHashMap<>()).put(hash, translated);
    }

    public String get(String langPair, int hash) {
        if (!enabled) return null;
        Map<Integer, String> langMap = diskCache.get(langPair);
        return (langMap != null) ? langMap.get(hash) : null;
    }

    private void load() {
        if (!file.exists()) return;
        try (InputStreamReader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            java.lang.reflect.Type type = new TypeToken<Map<String, Map<Integer, String>>>(){}.getType();
            Map<String, Map<Integer, String>> loaded = gson.fromJson(reader, type);
            if (loaded != null) {
                loaded.forEach((k, v) -> diskCache.put(k, new ConcurrentHashMap<>(v)));
                plugin.logDebug("CACHE-L3: Caricate " + getTotalEntries() + " traduzioni dalla cartella cache.");
            }
        } catch (Exception e) {
            plugin.logDebug("CACHE-L3: Errore caricamento: " + e.getMessage());
        }
    }

    public void persist() {
        if (!enabled || diskCache.isEmpty()) return;

        try (OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            gson.toJson(diskCache, writer);
            plugin.logDebug("CACHE-L3: Salvataggio in /cache/ completato.");
        } catch (IOException e) {
            plugin.logDebug("CACHE-L3: Errore salvataggio disco: " + e.getMessage());
        }
    }

    private int getTotalEntries() {
        return diskCache.values().stream().mapToInt(Map::size).sum();
    }
}