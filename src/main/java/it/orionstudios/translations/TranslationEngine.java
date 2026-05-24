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
            return size() > 1000;
        }
    });
    private final TranslationCacheL3 cacheL3;
    private final OkHttpClient httpClient;
    private static final Map<String, String> DIZIONARIO_RAPIDO = Map.of(
            "si", "yes",
            "no", "no",
            "ok", "ok",
            "ah", "ah"
    );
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
        if (text == null || text.isBlank()) {
            return CompletableFuture.completedFuture(text);
        }

        // Normalizzazione delle stringhe di lingua per evitare fallimenti di confronto
        String src = sourceLang != null ? sourceLang.trim().toLowerCase() : "it";
        String tgt = targetLang != null ? targetLang.trim().toLowerCase() : "en";

        if (src.equalsIgnoreCase(tgt)) {
            return CompletableFuture.completedFuture(text);
        }

        // --- INIZIO LOGICA BYPASS WORDS ---
        List<String> bypassWords = plugin.getConfig().getStringList("bypass_words");
        final List<String> extractedWords = new ArrayList<>();
        String maskedText = text;

        if (bypassWords != null && !bypassWords.isEmpty()) {
            // Costruiamo la regex dinamica per intercettare i termini completi (\b) in modo case-insensitive (?i)
            StringBuilder regexBuilder = new StringBuilder("(?i)\\b(");
            for (int i = 0; i < bypassWords.size(); i++) {
                regexBuilder.append(Pattern.quote(bypassWords.get(i)));
                if (i < bypassWords.size() - 1) {
                    regexBuilder.append("|");
                }
            }
            regexBuilder.append(")\\b");

            Matcher matcher = Pattern.compile(regexBuilder.toString()).matcher(text);
            StringBuffer sb = new StringBuffer();
            int idx = 0;
            while (matcher.find()) {
                extractedWords.add(matcher.group()); // Mantiene le maiuscole originali usate nel testo di origine
                matcher.appendReplacement(sb, "%%B_" + idx + "%%");
                idx++;
            }
            matcher.appendTail(sb);
            maskedText = sb.toString();
        }
        final String textToProcess = maskedText;
        // --- FINE LOGICA BYPASS WORDS ---

        // Fix per le parole corte e punteggiatura nel dizionario rapido (eseguito sul testo mascherato)
        String testoMinuscolo = textToProcess.trim().toLowerCase().replaceAll("[\\?\\!\\.\\,\\s]", "");
        if (DIZIONARIO_RAPIDO.containsKey(testoMinuscolo) && tgt.equals("en")) {
            String append = textToProcess.contains("?") ? "?" : (textToProcess.contains("!") ? "!" : "");
            String quickTranslation = DIZIONARIO_RAPIDO.get(testoMinuscolo) + append;
            return CompletableFuture.completedFuture(restoreBypassWords(quickTranslation, extractedWords));
        }

        // L'hash e le chiavi di cache vengono calcolati sulla stringa con i token intermedi
        int hash = textToProcess.hashCode();
        String langPairKey = src + "-" + tgt;
        String l1Key = langPairKey + ":" + hash;

        if (cacheL1.containsKey(l1Key)) {
            return CompletableFuture.completedFuture(restoreBypassWords(cacheL1.get(l1Key), extractedWords));
        }
        Map<Integer, String> langMap = cache.get(langPairKey);
        if (langMap != null && langMap.containsKey(hash)) {
            String cached = langMap.get(hash);
            cacheL1.put(l1Key, cached);
            return CompletableFuture.completedFuture(restoreBypassWords(cached, extractedWords));
        }
        String diskCached = cacheL3.get(langPairKey, hash);
        if (diskCached != null) {
            cache.computeIfAbsent(langPairKey, k -> new ConcurrentHashMap<>()).put(hash, diskCached);
            cacheL1.put(l1Key, diskCached);
            return CompletableFuture.completedFuture(restoreBypassWords(diskCached, extractedWords));
        }

        return CompletableFuture.supplyAsync(() -> {
            TranslationProvider provider = getProvider();
            if (provider == null) return restoreBypassWords(textToProcess, extractedWords);

            try {
                // Inviamo al provider il testo mascherato (senza le parole di bypass)
                String translated = provider.translate(src, tgt, textToProcess);

                if (translated != null && !translated.isBlank()) {
                    cache.computeIfAbsent(langPairKey, k -> new ConcurrentHashMap<>()).put(hash, translated);
                    cacheL1.put(l1Key, translated);
                    cacheL3.save(langPairKey, hash, translated);

                    return restoreBypassWords(translated, extractedWords);
                }
            } catch (Exception e) {
                plugin.getAnalyticsManager().logError("MP-101", "Errore traduzione: " + e.getMessage());
            }
            return restoreBypassWords(textToProcess, extractedWords);
        }, executors[Math.abs(balancerIndex.getAndIncrement() % executors.length)]);
    }

    /**
     * Helper interno per ripristinare i token %%B_x%% rimpiazzandoli con le parole rimosse all'inizio.
     */
    private String restoreBypassWords(String text, List<String> extractedWords) {
        if (text == null || extractedWords.isEmpty()) {
            return text;
        }
        String restored = text;
        for (int i = 0; i < extractedWords.size(); i++) {
            // Sostituisce sia la forma standard sia l'eventuale variazione in minuscolo generata da provider esterni
            restored = restored.replace("%%B_" + i + "%%", extractedWords.get(i));
            restored = restored.replace("%%b_" + i + "%%", extractedWords.get(i));
        }
        return restored;
    }

    private TranslationProvider getProvider() {
        String name = plugin.getConfig().getString("translator.active-provider", "google-free");
        return providers.get(name);
    }

    public void registerProvider(TranslationProvider p) { providers.put(p.name(), p); }

    public void warmup(List<String> texts, List<String> targetLanguages) {
        plugin.logDebug("ENGINE: Enabling all the systems...","DEBUG");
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
        plugin.logDebug("Saving on L3 Cache...", "DEBUG");
        for (ExecutorService executor : executors) {
            executor.shutdown();
        }
        cacheL3.persist();
    }
}