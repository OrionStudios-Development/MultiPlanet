package it.orionstudios.translations;

import it.orionstudios.MultiPlanet;
import it.orionstudios.translations.cache.TranslationCacheL3;
import okhttp3.OkHttpClient;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TranslationEngine {
    private final MultiPlanet plugin;
    private final Map<String, TranslationProvider> providers = new LinkedHashMap<>();
    private final Map<String, Map<Integer, String>> cache = new ConcurrentHashMap<>();
    private final ExecutorService[] executors = new ExecutorService[3];
    private final AtomicInteger balancerIndex = new AtomicInteger(0);
    private final AtomicInteger messageCounter = new AtomicInteger(0);
    private final Map<String, String> cacheL1 = Collections.synchronizedMap(new LinkedHashMap<String, String>(101, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > 1000; // Massimo 1000 messaggi in Hot Cache
        }
    });
    private final TranslationCacheL3 cacheL3;
    private final OkHttpClient httpClient;

    public TranslationEngine(MultiPlanet plugin) {
        this.plugin = plugin;
        this.cacheL3 = new TranslationCacheL3(plugin);
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .build();

        for (int i = 0; i < executors.length; i++) {
            final int id = i;
            executors[i] = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "MultiPlanet-Worker-" + id);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });
        }
    }

    public void incrementTrafficCount() {
        messageCounter.incrementAndGet();
    }

    public CompletableFuture<String> translate(String sourceLang, String targetLang, String text) {
        if (text == null || text.isBlank() || sourceLang.equalsIgnoreCase(targetLang)) {
            return CompletableFuture.completedFuture(text);
        }
        int hash = text.hashCode();
        String langPairKey = sourceLang.toLowerCase() + "-" + targetLang.toLowerCase();
        String l1Key = langPairKey + ":" + hash;
        if (cacheL1.containsKey(l1Key)) {
            return CompletableFuture.completedFuture(cacheL1.get(l1Key));
        }
        Map<Integer, String> langMap = cache.get(langPairKey);
        if (langMap != null && langMap.containsKey(hash)) {
            String cached = langMap.get(hash);
            cacheL1.put(l1Key, cached);
            return CompletableFuture.completedFuture(cached);
        }
        String diskCached = cacheL3.get(langPairKey, hash);
        if (diskCached != null) {
            cache.computeIfAbsent(langPairKey, k -> new ConcurrentHashMap<>()).put(hash, diskCached);
            cacheL1.put(l1Key, diskCached);
            return CompletableFuture.completedFuture(diskCached);
        }
        return CompletableFuture.supplyAsync(() -> {
            TranslationProvider provider = getProvider();
            if (provider == null) return text;

            try {
                String translated = provider.translate(sourceLang, targetLang, text);

                if (translated != null) {
                    cache.computeIfAbsent(langPairKey, k -> new ConcurrentHashMap<>()).put(hash, translated);
                    cacheL1.put(l1Key, translated);
                    cacheL3.save(langPairKey, hash, translated);
                    return translated;
                }
            } catch (Exception e) {
                plugin.getAnalyticsManager().logError("MP-101", "Errore: " + e.getMessage());
            }
            return text;
        }, executors[Math.abs(balancerIndex.getAndIncrement() % executors.length)]);
    }

    private TranslationProvider getProvider() {
        String name = plugin.getConfig().getString("translator.active-provider", "google-free");
        return providers.get(name);
    }

    public void registerProvider(TranslationProvider p) { providers.put(p.name(), p); }

    public void warmup(List<String> texts, List<String> targetLanguages) {
        plugin.logDebug("ENGINE: Avvio riscaldamento registri di memoria...");
        for (String text : texts) {
            for (String lang : targetLanguages) {
                this.translate("auto", lang, text);
            }
        }
    }
    public TranslationCacheL3 getCacheL3() {
        return cacheL3;
    }
    public void shutdown() {
        plugin.logDebug("Saving on L3 Cache...");
        for (ExecutorService executor : executors) {
            executor.shutdown();
        }
        cacheL3.persist();
    }
}