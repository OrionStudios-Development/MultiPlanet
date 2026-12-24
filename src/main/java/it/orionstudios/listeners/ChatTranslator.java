
package it.orionstudios.listeners;

import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.translations.cache.TranslationCache;
import it.orionstudios.utils.PluginNameProtector;
import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import me.clip.placeholderapi.PlaceholderAPI;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import net.kyori.adventure.audience.Audience;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class ChatTranslator implements Listener {

    private static final String REVISION = "chat-plugin-debug-v4";
    private static final String DEFAULT_LAYOUT = "%luckperms_prefix%%player_name%§8> §f%message%";

    private final MultiPlanet plugin;
    private final DatabaseManager database;
    private final TranslationCache cache;
    private final PlainTextComponentSerializer plain = PlainTextComponentSerializer.plainText();
    private final LegacyComponentSerializer legacy = LegacyComponentSerializer.legacySection();
    private final Map<TranslationCache.Key, CompletableFuture<String>> inFlight = new ConcurrentHashMap<>();
    private volatile String bypassFingerprint;
    private volatile long bypassFingerprintAt;

    public ChatTranslator(MultiPlanet plugin, DatabaseManager database) {
        this.plugin = plugin;
        this.database = database;
        this.cache = plugin.getCache();
    }

    private static String debugText(String text) {
        if (text == null) return "null";
        String compact = text.replace("\n", "\\n").replace("\r", "\\r");
        return compact.length() > 180 ? compact.substring(0, 180) + "..." : compact;
    }

    /**
     * Part of every cache key, so it used to be recomputed (stream + sort + toString) once per
     * message and per language. Refreshed at most every five seconds instead.
     */
    private String bypassFingerprint() {
        long now = System.nanoTime();
        String cached = bypassFingerprint;

        if (cached != null && now - bypassFingerprintAt < TimeUnit.SECONDS.toNanos(5)) {
            return cached;
        }

        String computed = computeBypassFingerprint();
        bypassFingerprint = computed;
        bypassFingerprintAt = now;
        return computed;
    }

    private String computeBypassFingerprint() {
        return plugin.getConfig().getStringList("bypass_words").stream()
                .filter(word -> word != null && !word.isBlank())
                .map(word -> word.toLowerCase(Locale.ROOT).trim())
                .distinct()
                .sorted()
                .toList()
                .toString();
    }

    private String normalizeLanguage(String language) {
        return language == null || language.isBlank()
                ? "en"
                : language.toLowerCase(Locale.ROOT);
    }

    private TranslationCache.Key createKey(String text, String language) {
        return new TranslationCache.Key(
                TranslationCache.Area.CHAT,
                normalizeLanguage(language),
                "PLAYER_CHAT",
                "global",
                text,
                REVISION + "-bypass-" + bypassFingerprint()
        );
    }

    private String getCached(String text, String language) {
        return cache.getIfPresent(createKey(text, language));
    }

    private CompletableFuture<String> translateCached(
            String text,
            String language,
            UUID senderId,
            String senderName,
            boolean internalMode
    ) {
        String target = normalizeLanguage(language);
        TranslationCache.Key key = createKey(text, target);

        String ready = cache.getIfPresent(key);
        plugin.logDebug("[CHAT] lang=" + target + " cacheRAM=" + (ready != null) + " source=" + debugText(text), "PROTECT");
        if (ready != null) {
            return CompletableFuture.completedFuture(ready);
        }

        CompletableFuture<String> future = inFlight.computeIfAbsent(key, ignored -> {
            CompletableFuture<String> result = new CompletableFuture<>();

            cache.lookup(key).whenComplete((stored, lookupError) -> {
                plugin.logDebug("[CHAT] cacheDB=" + (stored != null) + " error=" + (lookupError != null), "PROTECT");
                if (stored != null) {
                    result.complete(stored);
                    return;
                }

                if (lookupError != null) {
                    plugin.logDebug(
                            "Error while reading chat cache: " + lookupError.getMessage(),
                            "CACHE"
                    );
                }

                try {
                    PluginNameProtector.ProtectedText protectedText =
                            PluginNameProtector.protect(text);

                    plugin.getTranslationEngine().translateWithContext(
                            "auto",
                            target,
                            protectedText.text(),
                            senderId,
                            senderName,
                            internalMode
                    ).whenComplete((translated, translationError) -> {
                        if (translationError != null) {
                            result.completeExceptionally(translationError);
                            return;
                        }

                        try {
                            plugin.logDebug("[CHAT] provider=" + debugText(translated), "PROTECT");
                            String restored = translated == null
                                    ? null
                                    : protectedText.restore(translated);

                            plugin.logDebug("[CHAT] restored=" + debugText(restored) + " fallback=" + text.equals(restored), "PROTECT");
                            if (restored == null || restored.isBlank()) {
                                result.complete(text);
                                return;
                            }

                            cache.save(key, restored).whenComplete((unused, saveError) -> {
                                if (saveError != null) {
                                    plugin.logDebug(
                                            "Error while saving chat translation: " + saveError.getMessage(),
                                            "CACHE"
                                    );
                                }
                            });

                            result.complete(restored);
                        } catch (Exception e) {
                            result.completeExceptionally(e);
                        }
                    });
                } catch (Exception e) {
                    result.completeExceptionally(e);
                }
            });

            return result;
        });
        future.whenComplete((value, error) -> inFlight.remove(key, future));
        return future;
    }

    private Component replaceMessage(
            ChatRenderer renderer,
            Player source,
            Component displayName,
            Component originalMessage,
            String translated,
            net.kyori.adventure.audience.Audience viewer
    ) {
        Component replacement = Component.text(translated)
                .style(originalMessage.style());

        return renderer.render(source, displayName, replacement, viewer);
    }

    private void sendInternal(
            Player viewer,
            UUID senderId,
            String senderName,
            String layout,
            String message
    ) {
        if (!viewer.isOnline()) return;

        Player sender = Bukkit.getPlayer(senderId);
        if (sender == null || !sender.isOnline()) return;

        String prefix = layout;
        String token = "\uE100MULTIPLANET_MESSAGE\uE101";

        prefix = prefix.replace("%message%", token);

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            prefix = PlaceholderAPI.setPlaceholders(sender, prefix);
        }

        int position = prefix.indexOf(token);

        if (position < 0) {
            viewer.sendMessage(legacy.deserialize(prefix)
                    .append(Component.text(message)));
            return;
        }

        String before = prefix.substring(0, position);
        String after = prefix.substring(position + token.length());

        Component output = legacy.deserialize(before)
                .append(Component.text(message))
                .append(legacy.deserialize(after));

        viewer.sendMessage(output);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (!plugin.getConfig().getBoolean("translation.chat", true)) return;

        Player sender = event.getPlayer();
        UUID senderId = sender.getUniqueId();
        String senderName = sender.getName();
        Component originalMessage = event.message();
        String rawText = plain.serialize(originalMessage);

        if (rawText.isBlank()) return;

        String mode = plugin.getConfig().getString("chat.mode", "external");

        Map<UUID, String> languages = new HashMap<>();

        for (var audience : event.viewers()) {
            if (audience instanceof Player viewer) {
                languages.put(
                        viewer.getUniqueId(),
                        normalizeLanguage(database.getPlayerLanguageCached(viewer.getUniqueId()))
                );
            }
        }

        if ("internal".equalsIgnoreCase(mode)) {
            event.setCancelled(true);

            String layout = plugin.getConfig().getString("chat.layout", DEFAULT_LAYOUT);

            for (Map.Entry<UUID, String> entry : languages.entrySet()) {
                UUID viewerId = entry.getKey();
                String targetLanguage = entry.getValue();

                translateCached(rawText, targetLanguage, senderId, senderName, true)
                        .whenComplete((translated, error) -> {
                            if (!plugin.isEnabled()) return;

                            String result = error != null || translated == null
                                    ? rawText : translated;

                            Bukkit.getScheduler().runTask(plugin, () -> {
                                Player viewer = Bukkit.getPlayer(viewerId);
                                if (viewer != null && viewer.isOnline()) {
                                    sendInternal(viewer, senderId, senderName, layout, result);
                                }
                            });
                        });
            }
            return;
        }

        ChatRenderer previousRenderer = event.renderer();
        Component displayName = sender.displayName();

        Map<String, String> ready = new HashMap<>();
        Set<String> missing = new HashSet<>();

        for (String language : new HashSet<>(languages.values())) {
            String cached = getCached(rawText, language);
            if (cached != null && !cached.isBlank()) ready.put(language, cached);
            else missing.add(language);
        }

        // Viewers whose translation is not cached yet are taken out of this event and served as
        // soon as the provider answers: the chat thread is never blocked waiting for the network.
        Map<UUID, String> deferred = new HashMap<>();

        if (!missing.isEmpty()) {
            try {
                Iterator<Audience> iterator = event.viewers().iterator();
                while (iterator.hasNext()) {
                    Audience audience = iterator.next();
                    if (!(audience instanceof Player viewer)) continue;

                    String language = languages.get(viewer.getUniqueId());
                    if (language == null || !missing.contains(language)) continue;

                    deferred.put(viewer.getUniqueId(), language);
                    iterator.remove();
                }
            } catch (UnsupportedOperationException error) {
                // this Paper build does not allow editing the viewer list: keep everyone on the
                // original message and only warm the cache for the next one
                deferred.clear();
                plugin.logDebug("[CHAT] viewer list is immutable, deferred delivery disabled", "CHAT");
            }
        }

        for (String language : missing) {
            CompletableFuture<String> pending =
                    translateCached(rawText, language, senderId, senderName, false);

            if (deferred.isEmpty()) {
                pending.exceptionally(error -> {
                    plugin.logDebug("Chat translation failed: " + error.getMessage(), "CHAT");
                    return rawText;
                });
                continue;
            }

            pending.whenComplete((translated, error) -> {
                if (!plugin.isEnabled()) return;

                String result = error != null || translated == null || translated.isBlank()
                        ? rawText : translated;

                Bukkit.getScheduler().runTask(plugin, () -> {
                    deferred.forEach((viewerId, viewerLanguage) -> {
                        if (!language.equals(viewerLanguage)) return;

                        Player viewer = Bukkit.getPlayer(viewerId);
                        if (viewer == null || !viewer.isOnline()) return;

                        Component message = result.equals(rawText)
                                ? originalMessage
                                : Component.text(result).style(originalMessage.style());

                        viewer.sendMessage(previousRenderer.render(sender, displayName, message, viewer));
                    });
                });
            });
        }

        if (ready.isEmpty()) return;

        event.renderer((source, viewerName, message, viewer) -> {
            if (!(viewer instanceof Player playerViewer)) {
                return previousRenderer.render(source, viewerName, message, viewer);
            }

            String language = languages.get(playerViewer.getUniqueId());
            if (language == null) {
                return previousRenderer.render(source, viewerName, message, viewer);
            }

            String translated = ready.get(language);
            if (translated == null || translated.isBlank() || translated.equals(rawText)) {
                return previousRenderer.render(source, viewerName, message, viewer);
            }

            return replaceMessage(previousRenderer, source, viewerName, message, translated, viewer);
        });
    }
}
