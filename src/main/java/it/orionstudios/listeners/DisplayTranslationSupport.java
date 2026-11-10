
package it.orionstudios.listeners;

import it.orionstudios.MultiPlanet;
import it.orionstudios.translations.cache.TranslationCache;
import it.orionstudios.utils.PluginNameProtector;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class DisplayTranslationSupport {
    private static final Pattern PROTECTED = Pattern.compile("%[^%\\s]+%|\\$\\{[^}\\s]+}|\\{[A-Za-z0-9_:.#/-]+}|(?i)https?://\\S+|www\\.\\S+");
    private static final Pattern WORDS = Pattern.compile("\\p{L}{2,}");
    private static final String CACHE_REVISION = "display-v1";

    private final MultiPlanet plugin;
    private final String context;

    DisplayTranslationSupport(MultiPlanet plugin, String context) {
        this.plugin = plugin;
        this.context = context;
    }

    void clearCache() {
    }

    Component translate(Component component, Player player) {
        if (component == null || player == null || !player.isOnline()) return component;

        String language = plugin.getDatabaseManager().getPlayerLanguage(player.getUniqueId());
        if (language == null || language.isBlank() || language.equalsIgnoreCase("it") || language.equalsIgnoreCase("auto")) {
            return component;
        }

        try {
            return translateComponent(component, language.toLowerCase(Locale.ROOT));
        } catch (Exception e) {
            plugin.logDebug(context + ": " + e.getMessage(), "TRANSLATION");
            return component;
        }
    }

    private Component translateComponent(Component component, String language) {
        Component result = component;

        if (component instanceof TextComponent text) {
            String value = translateText(text.content(), language);
            if (!value.equals(text.content())) {
                result = text.content(value);
            }
        }

        HoverEvent<?> hover = component.hoverEvent();
        if (hover != null && hover.action() == HoverEvent.Action.SHOW_TEXT && hover.value() instanceof Component content) {
            Component changed = translateComponent(content, language);
            if (!changed.equals(content)) {
                result = result.hoverEvent(HoverEvent.showText(changed));
            }
        }

        if (!component.children().isEmpty()) {
            List<Component> children = new ArrayList<>();
            boolean changed = false;

            for (Component child : component.children()) {
                Component next = translateComponent(child, language);
                children.add(next);
                if (!next.equals(child)) changed = true;
            }

            if (changed) result = result.children(children);
        }

        return result;
    }

    private String translateText(String text, String language) {
        if (text == null || text.isBlank()) return text;

        Matcher matcher = PROTECTED.matcher(text);
        StringBuilder result = new StringBuilder();
        int from = 0;

        while (matcher.find()) {
            result.append(translatePart(text.substring(from, matcher.start()), language));
            result.append(matcher.group());
            from = matcher.end();
        }

        result.append(translatePart(text.substring(from), language));
        return result.toString();
    }

    private String translatePart(String text, String language) {
        if (!WORDS.matcher(text).find()) return text;

        int start = 0;
        int end = text.length();

        while (start < end && Character.isWhitespace(text.charAt(start))) start++;
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) end--;

        String core = text.substring(start, end);
        if (core.isEmpty()) return text;

        TranslationCache cache = plugin.getCache();

        TranslationCache.Key key = new TranslationCache.Key(
                TranslationCache.Area.OTHER,
                language,
                context,
                "auto",
                core,
                CACHE_REVISION
        );

        try {
            String cached = cache.lookup(key).join();

            if (cached != null && !cached.isBlank() && !cached.equals(core)) {
                plugin.logDebug(context + " cache HIT: " + language, "TRANSLATION");
                return text.substring(0, start) + cached + text.substring(end);
            }
        } catch (CompletionException error) {
            plugin.logDebug(context + " Redis lookup: " + error.getMessage(), "TRANSLATION");
        }

        try {
            PluginNameProtector.ProtectedText protectedText = PluginNameProtector.protect(core);

            String translated = plugin.getTranslationEngine().translateSync(
                    "auto",
                    language,
                    protectedText.text()
            );

            if (translated == null || translated.isBlank() || translated.equals(protectedText.text())) {
                return text;
            }

            String restored = protectedText.restore(translated);

            if (restored == null || restored.isBlank() || restored.equals(core)) {
                return text;
            }

            try {
                cache.save(key, restored).join();
                plugin.logDebug(context + " saved in Redis: " + language, "TRANSLATION");
            } catch (CompletionException error) {
                plugin.logDebug(context + " Redis save: " + error.getMessage(), "TRANSLATION");
            }

            return text.substring(0, start) + restored + text.substring(end);

        } catch (Exception error) {
            plugin.logDebug(context + " translation: " + error.getMessage(), "TRANSLATION");
            return text;
        }
    }
}
