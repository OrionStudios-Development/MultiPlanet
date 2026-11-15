
package it.orionstudios.translations;

import it.orionstudios.MultiPlanet;
import it.orionstudios.translations.cache.TranslationCache;
import org.bukkit.configuration.ConfigurationSection;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.*;

public class TranslationEngine {
    private static final String REVISION = "engine-v3";
    private static final Pattern PROTECTED = Pattern.compile("\\[/?C\\d+\\]|%%B_\\d+%%|[❖⌂◊]\\d+[❖⌂◊]|%[^%\\s]+%|§x(?:§[0-9a-fA-F]){6}|§[0-9a-fA-Fk-oK-OrR]|\\uE000|\\uE001|\\uE002|\\uE003", Pattern.CASE_INSENSITIVE);
    private static final char CUSTOM_TOKEN = '\u2756';
    private static final Pattern CUSTOM_TOKEN_PATTERN = Pattern.compile("\\u2756(\\d+)\\u2756");
    private static final Pattern BYPASS_TOKEN_PATTERN = Pattern.compile("%%B_(\\d+)%%", Pattern.CASE_INSENSITIVE);
    private static final long PROVIDER_TIMEOUT_SECONDS = 10;
    private final MultiPlanet plugin;
    private final TranslationCache translationCache;
    private final Map<String, TranslationProvider> providers = new ConcurrentHashMap<>();
    private final Map<TranslationCache.Key, CompletableFuture<String>> inFlight = new ConcurrentHashMap<>();
    private final AtomicInteger messageCounter = new AtomicInteger();
    private final AtomicInteger workerCounter = new AtomicInteger();
    private final ExecutorService translationExecutor =
            Executors.newFixedThreadPool(
                    Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors())),
                    runnable -> {
                        Thread thread = new Thread(
                                runnable,
                                "MultiPlanet-Translation-" + workerCounter.incrementAndGet()
                        );

                        thread.setDaemon(true);
                        return thread;
                    }
            );
    private volatile Map<String, Map<String, String>> customTranslationIndex = Map.of();
    private volatile Pattern customPattern;
    private volatile boolean shutdown;

    public TranslationEngine(MultiPlanet plugin, TranslationCache translationCache) {
        this.plugin = Objects.requireNonNull(plugin);
        this.translationCache = Objects.requireNonNull(translationCache);
        reloadCustomTranslations();
    }

    public CompletableFuture<String> translateAsync(String sourceLang, String targetLang, String text) {
        return translateWithContext(sourceLang, targetLang, text, null, null, false);
    }

    public CompletableFuture<String> translate(String sourceLang, String targetLang, String text) {
        return translateAsync(sourceLang, targetLang, text);
    }

    public CompletableFuture<String> translateWithContext(String sourceLang, String targetLang, String text, UUID playerUUID, String playerName, boolean internalMode) {
        if (text == null || text.isBlank() || shutdown || !plugin.isEnabled()) return CompletableFuture.completedFuture(text);
        if (plugin.getExtensionManager() != null) plugin.getExtensionManager().publish(new it.orionstudios.extensions.api.events.TranslationRequestedEvent(playerUUID, sourceLang, targetLang, text));
        String src = normalizeLanguage(sourceLang, "auto");
        String tgt = normalizeLanguage(targetLang, "en");
        if (src.equals(tgt)) return CompletableFuture.completedFuture(text);
        Prepared prepared = prepare(text, tgt);
        if (prepared.masked().isBlank()) return CompletableFuture.completedFuture(text);
        TranslationCache.Key key = key(src, tgt, prepared.masked());
        String hit = translationCache.getIfPresent(key);
        if (hit != null) {
            String result = finish(hit, prepared);
            if (plugin.getExtensionManager() != null) plugin.getExtensionManager().publish(new it.orionstudios.extensions.api.events.TranslationCompletedEvent(playerUUID, src, tgt, text, result));
            return CompletableFuture.completedFuture(result);
        }
        CompletableFuture<String> shared = inFlight.computeIfAbsent(key, k -> {
            CompletableFuture<String> request = translationCache.lookup(k)
                    .handle((stored, error) -> {
                        if (error != null) plugin.logDebug("Engine cache lookup failed: " + error.getMessage(), "DEBUG");
                        return stored;
                    })
                    .thenCompose(stored -> stored != null ? CompletableFuture.completedFuture(stored) : translateProtected(src, tgt, prepared.masked())
                            .thenCompose(translated -> {
                                if (translated == null || translated.isBlank() || !validTokens(prepared.masked(), translated)) return CompletableFuture.completedFuture(prepared.masked());
                                messageCounter.incrementAndGet();
                                return translationCache.save(k, translated)
                                        .exceptionally(error -> {
                                            plugin.logDebug("Engine cache save failed: " + error.getMessage(), "DEBUG");
                                            return null;
                                        }).thenApply(unused -> translated);
                            }))
                    .exceptionally(error -> {
                        plugin.logDebug("Translation failed: " + error.getMessage(), "ERROR");
                        if (plugin.getExtensionManager() != null) plugin.getExtensionManager().publish(new it.orionstudios.extensions.api.events.TranslationFailedEvent(playerUUID, src, tgt, text, String.valueOf(error.getMessage())));
                        return prepared.masked();
                    });
            request.whenComplete((result, error) -> inFlight.remove(k, request));
            return request;
        });
        return shared.thenApply(raw -> finish(raw, prepared)).thenApply(result -> {
            if (plugin.getExtensionManager() != null) plugin.getExtensionManager().publish(new it.orionstudios.extensions.api.events.TranslationCompletedEvent(playerUUID, src, tgt, text, result));
            return result;
        });
    }

    private TranslationCache.Key key(String source, String target, String text) {
        return new TranslationCache.Key(TranslationCache.Area.OTHER, target, "ENGINE_" + source, "global", text, REVISION);
    }

    private String normalizeLanguage(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim().toLowerCase(Locale.ROOT);
    }

    private record Prepared(String masked, List<String> bypass, List<String> custom) {}

    private Prepared prepare(String text, String target) {
        List<String> bypass = new ArrayList<>();
        String masked = text;
        List<String> words = plugin.getConfig().getStringList("bypass_words");
        if (!words.isEmpty()) {
            List<String> sorted = words.stream().filter(s -> s != null && !s.isBlank()).distinct().sorted(Comparator.comparingInt(String::length).reversed()).toList();
            if (!sorted.isEmpty()) {
                Pattern pattern = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}_])(?:" + String.join("|", sorted.stream().map(Pattern::quote).toList()) + ")(?![\\p{L}\\p{N}_])");
                Matcher matcher = pattern.matcher(masked);
                StringBuffer sb = new StringBuffer();
                while (matcher.find()) {
                    String token = "%%B_" + bypass.size() + "%%";
                    bypass.add(matcher.group());
                    matcher.appendReplacement(sb, Matcher.quoteReplacement(token));
                }
                matcher.appendTail(sb);
                masked = sb.toString();
            }
        }
        List<String> custom = new ArrayList<>();
        masked = applyCustomTranslations(masked, target, custom);
        return new Prepared(masked, List.copyOf(bypass), List.copyOf(custom));
    }

    private String finish(String text, Prepared prepared) {
        if (text == null) return null;
        Matcher matcher = BYPASS_TOKEN_PATTERN.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            int index = Integer.parseInt(matcher.group(1));
            matcher.appendReplacement(sb, Matcher.quoteReplacement(index < prepared.bypass().size() ? prepared.bypass().get(index) : matcher.group()));
        }
        matcher.appendTail(sb);
        matcher = CUSTOM_TOKEN_PATTERN.matcher(sb.toString());
        sb = new StringBuffer();
        while (matcher.find()) {
            int index = Integer.parseInt(matcher.group(1));
            matcher.appendReplacement(sb, Matcher.quoteReplacement(index < prepared.custom().size() ? prepared.custom().get(index) : matcher.group()));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private boolean validTokens(String source, String translated) {
        Matcher matcher = BYPASS_TOKEN_PATTERN.matcher(source);
        while (matcher.find()) if (!translated.toLowerCase(Locale.ROOT).contains(matcher.group().toLowerCase(Locale.ROOT))) return false;
        matcher = CUSTOM_TOKEN_PATTERN.matcher(source);
        while (matcher.find()) if (!translated.contains(matcher.group())) return false;
        return true;
    }

    public void reloadCustomTranslations() {
        Map<String, Map<String, String>> index = new HashMap<>();
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("custom-translation");
        if (section != null) {
            for (String entryKey : section.getKeys(false)) {
                ConfigurationSection entry = section.getConfigurationSection(entryKey);
                if (entry == null) continue;
                Map<String, String> languages = new HashMap<>();
                for (String code : entry.getKeys(false)) {
                    String value = entry.getString(code);
                    if (value != null && !value.isBlank()) languages.put(code.toLowerCase(Locale.ROOT), value);
                }
                if (languages.isEmpty()) continue;
                Map<String, String> frozen = Map.copyOf(languages);
                for (String trigger : languages.values()) index.put(trigger.toLowerCase(Locale.ROOT), frozen);
            }
        }
        List<String> triggers = index.keySet().stream().sorted(Comparator.comparingInt(String::length).reversed()).toList();
        customTranslationIndex = Map.copyOf(index);
        customPattern = triggers.isEmpty() ? null : Pattern.compile("(?iu)(?<![\\p{L}\\p{N}_])(?:" + String.join("|", triggers.stream().map(Pattern::quote).toList()) + ")(?![\\p{L}\\p{N}_])");
    }

    private String applyCustomTranslations(String text, String target, List<String> replacements) {
        Pattern pattern = customPattern;
        Map<String, Map<String, String>> index = customTranslationIndex;
        if (pattern == null) return text;
        Matcher matcher = pattern.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            Map<String, String> translations = index.get(matcher.group().toLowerCase(Locale.ROOT));
            String replacement = translations == null ? null : translations.get(target);
            if (replacement == null) continue;
            String token = CUSTOM_TOKEN + String.valueOf(replacements.size()) + CUSTOM_TOKEN;
            replacements.add(replacement);
            matcher.appendReplacement(sb, Matcher.quoteReplacement(token));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private CompletableFuture<String> translateProtected(String source, String target, String text) {
        Matcher matcher = PROTECTED.matcher(text);
        List<String> parts = new ArrayList<>();
        List<Boolean> protectedParts = new ArrayList<>();
        int previous = 0;
        while (matcher.find()) {
            if (matcher.start() > previous) {
                parts.add(text.substring(previous, matcher.start()));
                protectedParts.add(false);
            }
            parts.add(matcher.group());
            protectedParts.add(true);
            previous = matcher.end();
        }
        if (previous < text.length()) {
            parts.add(text.substring(previous));
            protectedParts.add(false);
        }
        CompletableFuture<StringBuilder> chain = CompletableFuture.completedFuture(new StringBuilder());
        for (int i = 0; i < parts.size(); i++) {
            String part = parts.get(i);
            if (protectedParts.get(i) || !part.matches("(?s).*\\p{L}.*")) {
                chain = chain.thenApply(builder -> builder.append(part));
                continue;
            }
            int start = 0;
            int end = part.length();
            while (start < end && Character.isWhitespace(part.charAt(start))) start++;
            while (end > start && Character.isWhitespace(part.charAt(end - 1))) end--;
            String prefix = part.substring(0, start);
            String suffix = part.substring(end);
            String content = part.substring(start, end);
            chain = chain.thenCompose(builder -> tryProviders(orderedProviders(), 0, source, target, content)
                    .thenApply(translated -> builder.append(prefix).append(translated).append(suffix)));
        }
        return chain.thenApply(StringBuilder::toString);
    }

    private List<TranslationProvider> orderedProviders() {
        List<TranslationProvider> ordered = new ArrayList<>();
        TranslationProvider primary = getProvider();
        if (primary != null) ordered.add(primary);
        for (TranslationProvider provider : providers.values()) if (provider != primary) ordered.add(provider);
        return ordered;
    }

    private CompletableFuture<String> tryProviders(
            List<TranslationProvider> ordered,
            int index,
            String source,
            String target,
            String text
    ) {
        if (index >= ordered.size()) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException(
                            "All translation providers failed; inspect individual provider errors above"
                    )
            );
        }

        TranslationProvider provider = ordered.get(index);

        CompletableFuture<String> attempt = CompletableFuture
                .supplyAsync(() -> {
                    CompletableFuture<String> future =
                            null;
                    try {
                        future = provider.translate(source, target, text);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }

                    if (future == null) {
                        throw new IllegalStateException(
                                "Provider returned null future"
                        );
                    }

                    return future;
                }, translationExecutor)
                .thenCompose(future -> future)
                .completeOnTimeout(
                        null,
                        PROVIDER_TIMEOUT_SECONDS,
                        TimeUnit.SECONDS
                );

        return attempt.handle((result, error) -> {
            if (error == null
                    && result != null
                    && !result.isBlank()
                    && validTokens(text, result)) {

                return CompletableFuture.completedFuture(result);
            }

            if (error != null) {
                Throwable cause = error;

                while (cause.getCause() != null && cause != cause.getCause()) {
                    cause = cause.getCause();
                }

                plugin.logDebug(
                        "Provider " + provider.name()
                                + " failed (" + cause.getClass().getSimpleName()
                                + "): " + cause.getMessage(),
                        "ERROR"
                );

            } else if (result == null) {
                plugin.logDebug(
                        "Provider " + provider.name()
                                + " timed out or returned null after "
                                + PROVIDER_TIMEOUT_SECONDS + "s",
                        "WARN"
                );

            } else if (result.isBlank()) {
                plugin.logDebug(
                        "Provider " + provider.name() + " returned blank text",
                        "WARN"
                );

            } else {
                plugin.logDebug(
                        "Provider " + provider.name()
                                + " changed protected tokens; translation rejected",
                        "WARN"
                );
            }

            return tryProviders(
                    ordered,
                    index + 1,
                    source,
                    target,
                    text
            );

        }).thenCompose(future -> future);
    }

    public String translateSync(String sourceLang, String targetLang, String text) {
        if (text == null || text.isBlank() || shutdown) return text;
        String source = normalizeLanguage(sourceLang, "auto");
        String target = normalizeLanguage(targetLang, "en");
        if (source.equals(target)) return text;
        Prepared prepared = prepare(text, target);
        String cached = translationCache.getIfPresent(key(source, target, prepared.masked()));
        if (cached != null) return finish(cached, prepared);
        translateWithContext(source, target, text, null, null, false);
        return text;
    }

    private TranslationProvider getProvider() {
        String name = plugin.getConfig().getString("translation.active-provider", "google-free");
        TranslationProvider provider = providers.get(name);
        if (provider == null && !providers.isEmpty()) provider = providers.values().iterator().next();
        return provider;
    }

    public void registerProvider(TranslationProvider provider) {
        if (provider != null) providers.put(provider.name(), provider);
    }

    public void warmUp() {
        for (TranslationProvider provider : providers.values()) {
            CompletableFuture
                    .supplyAsync(() -> {
                        CompletableFuture<String> future =
                                null;
                        try {
                            future = provider.translate("en", "es", "hello");
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }

                        if (future == null) {
                            throw new IllegalStateException(
                                    "Provider returned null future"
                            );
                        }

                        return future;
                    }, translationExecutor)
                    .thenCompose(future -> future)
                    .whenComplete((value, error) -> {
                        if (error != null) {
                            plugin.logDebug(
                                    "Warm-up " + provider.name()
                                            + ": " + error.getMessage(),
                                    "DEBUG"
                            );
                        }
                    });
        }
    }

    public void shutdown() {
        shutdown = true;
        inFlight.clear();
        providers.clear();
        translationExecutor.shutdownNow();
    }
}


