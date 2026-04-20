package it.orionstudios.translations;

import it.orionstudios.MultiPlanet;
import java.util.*;
import java.util.concurrent.*;

public class TranslationEngine {

    private final MultiPlanet plugin;
    private final Map<String, TranslationProvider> providers = new LinkedHashMap<>();
    private final Map<String, Map<Integer, String>> cache = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newFixedThreadPool(4);

    public TranslationEngine(MultiPlanet plugin) {
        this.plugin = plugin;
    }

    public void registerProvider(TranslationProvider provider) {
        providers.put(provider.name(), provider);
    }

    public String translate(String sourceLang, String targetLang, String text) {
        if (text == null || text.isBlank()) return text;
        if (sourceLang.equalsIgnoreCase(targetLang)) return text;
        int hash = text.hashCode();
        String cacheKey = buildKey(sourceLang, targetLang);
        String cached = getCached(cacheKey, hash);
        if (cached != null) return cached;
        TranslationProvider provider = getProvider();
        if (provider == null) return text;
        try {
            String result = provider.translate(sourceLang, targetLang, text);
            if (result == null || result.isBlank()) return text;
            if (isSameLanguage(text, result)) return text;
            putCache(cacheKey, hash, result);
            return result;
        } catch (Exception e) {
            plugin.logDebug("[Translation ERROR] " + e.getMessage());
            return text;
        }
    }
    private String buildKey(String s, String t) {
        return s.toLowerCase() + "-" + t.toLowerCase();
    }
    private String getCached(String key, int hash) {
        Map<Integer, String> map = cache.get(key);
        if (map == null) return null;
        return map.get(hash);
    }
    private void putCache(String key, int hash, String value) {
        cache.computeIfAbsent(key, k -> new ConcurrentHashMap<>())
                .put(hash, value);
    }
    private TranslationProvider getProvider() {
        String name = plugin.getConfig().getString("translator.active-provider", "google");
        return providers.get(name);
    }
    private boolean isSameLanguage(String original, String translated) {
        if (translated == null) return false;
        String o = original.trim().toLowerCase();
        String t = translated.trim().toLowerCase();
        if (o.equals(t)) return true;
        return o.length() > 10 && t.length() > 10 && o.equalsIgnoreCase(t);
    }
}