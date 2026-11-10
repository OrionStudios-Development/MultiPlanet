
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

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public class ChatTranslator implements Listener {

    private static final String REVISION = "chat-plugin-debug-v4";
    private static final String DEFAULT_LAYOUT = "%luckperms_prefix%%player_name%§8> §f%message%";

    private final MultiPlanet plugin;
    private final DatabaseManager database;
    private final TranslationCache cache;
    private final PlainTextComponentSerializer plain = PlainTextComponentSerializer.plainText();
    private final LegacyComponentSerializer legacy = LegacyComponentSerializer.legacySection();
    private final Map<TranslationCache.Key, CompletableFuture<String>> inFlight = new ConcurrentHashMap<>();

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

    private String bypassFingerprint() {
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

    private void warmTranslation(
            String text,
            String language,
            UUID senderId,
            String senderName,
            boolean internalMode
    ) {
        translateCached(text, language, senderId, senderName, internalMode)
                .exceptionally(error -> {
                    plugin.logDebug(
                            "Chat translation failed: " + error.getMessage(),
                            "CHAT"
                    );
                    return text;
                });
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
                        normalizeLanguage(database.getPlayerLanguage(viewer.getUniqueId()))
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

        Map<String, CompletableFuture<String>> pending = new HashMap<>();

        for (String language : new java.util.HashSet<>(languages.values())) {
            pending.put(
                    language,
                    translateCached(rawText, language, senderId, senderName, false)
            );
        }

        try {
            CompletableFuture.allOf(
                    pending.values().toArray(new CompletableFuture[0])
            ).orTimeout(4, java.util.concurrent.TimeUnit.SECONDS).join();
        } catch (Exception error) {
            plugin.getLogger().warning(
                    "[MultiPlanet] Chat translation timed out: "
                            + error.getMessage()
            );
        }

        Map<String, String> translations = new HashMap<>();

        pending.forEach((language, future) -> {
            try {
                String translated = future.getNow(rawText);

                translations.put(
                        language,
                        translated == null || translated.isBlank()
                                ? rawText : translated
                );
            } catch (Exception error) {
                translations.put(language, rawText);
                plugin.getLogger().warning(
                        "[MultiPlanet] Translation failed for " + language
                                + ": " + error.getMessage()
                );
            }
        });

        event.renderer((source, displayName, message, viewer) -> {
            if (!(viewer instanceof Player playerViewer)) {
                return previousRenderer.render(source, displayName, message, viewer);
            }

            String language = languages.get(playerViewer.getUniqueId());

            if (language == null) {
                return previousRenderer.render(source, displayName, message, viewer);
            }

            String translated = translations.get(language);

            if (translated == null || translated.isBlank()
                    || translated.equals(rawText)) {
                return previousRenderer.render(source, displayName, message, viewer);
            }

            return replaceMessage(
                    previousRenderer,
                    source,
                    displayName,
                    message,
                    translated,
                    viewer
            );
        });
    }
}
