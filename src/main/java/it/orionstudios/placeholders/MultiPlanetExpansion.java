
package it.orionstudios.placeholders;

import it.orionstudios.MultiPlanet;
import it.orionstudios.hooks.tab.TabTranslator;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.utils.ColorFormatter;
import it.orionstudios.utils.NormalizeText;
import me.clip.placeholderapi.PlaceholderAPI;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MultiPlanetExpansion extends PlaceholderExpansion {

    private final MultiPlanet plugin;
    private final DatabaseManager database;
    private final NormalizeText normalize = new NormalizeText();
    private final TabTranslator tabTranslator;

    private static final int MAX_CACHE_ENTRIES = 10_000;

    private final Map<String, String> translationCache =
            Collections.synchronizedMap(
                    new LinkedHashMap<>(256, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(
                                Map.Entry<String, String> eldest) {
                            return size() > MAX_CACHE_ENTRIES;
                        }
                    });

    private final Set<String> pendingTranslations =
            ConcurrentHashMap.newKeySet();

    private static final char FORMAT_TOKEN = '\uE002';
    private static final char PERCENT_MASK = '\uE000';
    private static final char PH_TOKEN = '\uE001';
    private static final char SMALLCAPS_START = '\uE002';
    private static final char SMALLCAPS_END = '\uE003';

    private static final Pattern PLACEHOLDER_PAT =
            Pattern.compile("%[^%\\s]+%");

    private static final Pattern LEGACY_CODES = Pattern.compile(
            "(?i)&#[0-9a-f]{6}|&[0-9a-fk-or]"
                    + "|§x(?:§[0-9a-f]){6}|§[0-9a-fk-or]"
    );

    private record ColorStop(int position, String code) {}

    private record TranslationInput(
            String text,
            List<String> placeholders,
            List<ColorStop> colors,
            List<String> styles,
            int sourceVisibleLength
    ) {}

    public MultiPlanetExpansion(MultiPlanet plugin, DatabaseManager dbManager) {
        this.plugin = plugin;
        this.database = dbManager;
        this.tabTranslator = new TabTranslator(plugin, dbManager);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "multiplanet";
    }

    @Override
    public @NotNull String getAuthor() {
        return "MultiPlanet";
    }

    @Override
    public @NotNull String getVersion() {
        return "0.2.6";
    }

    @Override
    public boolean persist() {
        return true;
    }

    public void clearCache() {
        translationCache.clear();
        pendingTranslations.clear();
    }

    @Override
    public String onPlaceholderRequest(Player player, @NotNull String params) {
        if (player == null) return null;
        if (params.startsWith("tabtranslate_")) {
            String rawTab = params.substring("tabtranslate_".length()).replace(PERCENT_MASK, '%');
            return tabTranslator.translateLine(rawTab, player.getUniqueId());
        }
        if (!params.startsWith("translate_")) return null;


        String raw = params.substring("translate_".length())
                .replace(PERCENT_MASK, '%');

        String lang = database.getPlayerLanguageCached(player.getUniqueId());

        if (lang == null || lang.equalsIgnoreCase("auto")
                || plugin.getLanguages().isSourceLanguage(lang)) {
            return applyAndColorize(player, raw);
        }

        String bypassRevision = plugin.getConfig().getStringList("bypass_words").stream()
                .filter(word -> word != null && !word.isBlank())
                .map(word -> word.toLowerCase(java.util.Locale.ROOT).trim())
                .distinct().sorted().toList().toString();
        String cacheKey = lang + "|" + bypassRevision + "|" + raw;
        String cached = translationCache.get(cacheKey);

        if (cached != null) {
            return applyAndColorize(player, cached);
        }

        String fallback = MultiPlanet.colorize(raw);

        if (!pendingTranslations.add(cacheKey)) {
            return applyAndColorize(player, fallback);
        }

        try {
            TranslationInput input = prepareInput(raw);

            if (input.text().isBlank()
                    || !input.text().matches("(?s).*\\p{L}.*")) {
                translationCache.put(cacheKey, fallback);
                pendingTranslations.remove(cacheKey);
                return applyAndColorize(player, fallback);
            }

            plugin.getTranslationEngine()
                    .translate("auto", lang, input.text())
                    .thenAccept(translated -> {
                        try {
                            if (translated == null || translated.isBlank()) {
                                translationCache.put(cacheKey, fallback);
                                return;
                            }

                            String restored = restoreInput(
                                    translated.trim(), input);

                            translationCache.put(cacheKey, restored);
                        } catch (Exception ex) {
                            plugin.logDebug(
                                    "MultiPlanet hologram translation restore failed: "
                                            + ex.getMessage(), "ERROR");
                            translationCache.put(cacheKey, fallback);
                        } finally {
                            pendingTranslations.remove(cacheKey);
                        }
                    })
                    .exceptionally(ex -> {
                        pendingTranslations.remove(cacheKey);
                        plugin.logDebug("MultiPlanet translation failed: " + ex.getMessage(), "ERROR");
                        return null;
                    });

            return applyAndColorize(player, fallback);

        } catch (Exception ex) {
            pendingTranslations.remove(cacheKey);
            return applyAndColorize(player, fallback);
        }
    }

    private TranslationInput prepareInput(String raw) {
        List<String> placeholders = new ArrayList<>();
        List<ColorStop> colors = new ArrayList<>();
        List<String> styles = new ArrayList<>();

        Matcher codes = LEGACY_CODES.matcher(raw);

        int sourcePosition = 0;
        int last = 0;

        while (codes.find()) {
            String prefix = raw.substring(last, codes.start());
            sourcePosition += countVisible(ColorFormatter.strip(prefix));

            String code = codes.group();

            if (code.regionMatches(true, 0, "&#", 0, 2)
                    || code.regionMatches(true, 0, "§x", 0, 2)) {
                colors.add(new ColorStop(sourcePosition, code));
            } else {
                char c = Character.toLowerCase(code.charAt(1));

                if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')) {
                    colors.add(new ColorStop(sourcePosition, code));
                } else if (c >= 'k' && c <= 'o' && !styles.contains(code)) {
                    styles.add(code);
                }
            }

            last = codes.end();
        }

        sourcePosition += countVisible(
                ColorFormatter.strip(raw.substring(last))
        );

        String plain = ColorFormatter.strip(raw);
        Matcher matcher = PLACEHOLDER_PAT.matcher(plain);
        StringBuilder protectedText = new StringBuilder();

        last = 0;

        while (matcher.find()) {
            protectedText.append(plain, last, matcher.start());

            int index = placeholders.size();
            placeholders.add(matcher.group());

            protectedText.append(PH_TOKEN)
                    .append(index)
                    .append(PH_TOKEN);

            last = matcher.end();
        }

        protectedText.append(plain.substring(last));

        String prepared = markAndNormalizeSmallCaps(
                protectedText.toString()
        );

        return new TranslationInput(
                prepared,
                placeholders,
                colors,
                styles,
                sourcePosition
        );
    }

    private void addDistinctColor(List<String> colors, String code) {
        if (colors.isEmpty()
                || !colors.get(colors.size() - 1).equalsIgnoreCase(code)) {
            colors.add(code);
        }
    }

    private void appendTextSegment(
            String segment,
            StringBuilder output,
            List<String> placeholders,
            List<Boolean> smallCapsSegments) {

        if (segment.isEmpty()) {
            return;
        }

        String plain = ColorFormatter.strip(segment);
        boolean smallCaps = normalize.isSmallCaps(plain);
        String prepared = smallCaps
                ? normalize.normalizeSmallCaps(plain)
                : plain;

        output.append(prepared);
        smallCapsSegments.add(smallCaps);
    }

    private String markAndNormalizeSmallCaps(String input) {
        StringBuilder result = new StringBuilder();
        boolean inSmallCaps = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            boolean smallCaps = normalize.isSmallCaps(
                    String.valueOf(c)
            );

            if (smallCaps) {
                if (!inSmallCaps) {
                    result.append(SMALLCAPS_START);
                    inSmallCaps = true;
                }

                result.append(normalize.normalizeSmallCaps(
                        String.valueOf(c)
                ));
                continue;
            }
            if (inSmallCaps
                    && (Character.isLetter(c) || c == PH_TOKEN)) {
                result.append(SMALLCAPS_END);
                inSmallCaps = false;
            }

            result.append(c);
        }

        if (inSmallCaps) {
            result.append(SMALLCAPS_END);
        }

        return result.toString();
    }

    private String restoreSmallCaps(String input) {
        StringBuilder result = new StringBuilder();
        int cursor = 0;

        while (true) {
            int start = input.indexOf(SMALLCAPS_START, cursor);

            if (start < 0) {
                result.append(input.substring(cursor));
                break;
            }

            int end = input.indexOf(SMALLCAPS_END, start + 1);

            if (end < 0) {
                result.append(input, cursor, start);
                result.append(input.substring(start + 1));
                break;
            }

            result.append(input, cursor, start);

            String segment = input.substring(start + 1, end);
            result.append(normalize.convertToSmallCaps(segment));

            cursor = end + 1;
        }

        return result.toString();
    }

    private String restoreInput(
            String translated,
            TranslationInput input
    ) {
        String result = restoreSmallCaps(translated);

        for (int i = 0; i < input.placeholders().size(); i++) {
            String token = "" + PH_TOKEN + i + PH_TOKEN;

            result = result.replace(
                    token,
                    input.placeholders().get(i)
            );
        }

        return rebuildColors(
                result,
                input.colors(),
                input.styles(),
                input.sourceVisibleLength()
        ).trim();
    }
    private String rebuildColors(
            String text,
            List<ColorStop> colors,
            List<String> styles,
            int sourceVisibleLength
    ) {
        if (colors.isEmpty() && styles.isEmpty()) {
            return text;
        }

        int totalVisible = countVisible(text);
        List<ColorStop> mappedColors = new ArrayList<>();

        for (ColorStop stop : colors) {
            int targetPosition;

            if (sourceVisibleLength <= 0 || totalVisible <= 0) {
                targetPosition = 0;
            } else {
                targetPosition = (int) Math.round(
                        (double) stop.position()
                                * totalVisible
                                / sourceVisibleLength
                );
            }

            targetPosition = Math.clamp(targetPosition,
                    0, Math.max(0, totalVisible - 1));

            mappedColors.add(
                    new ColorStop(targetPosition, stop.code())
            );
        }

        mappedColors.sort(
                java.util.Comparator.comparingInt(ColorStop::position)
        );

        StringBuilder result = new StringBuilder();
        Matcher placeholders = PLACEHOLDER_PAT.matcher(text);

        int colorIndex = 0;
        int visiblePosition = 0;
        int currentColorPosition = -1;
        int cursor = 0;

        for (String style : styles) {
            result.append(style);
        }

        while (cursor < text.length()) {
            placeholders.region(cursor, text.length());

            if (placeholders.lookingAt()) {
                String placeholder = placeholders.group();
                result.append(placeholder);

                visiblePosition += countVisible(placeholder);
                cursor = placeholders.end();
                continue;
            }

            char c = text.charAt(cursor);

            while (colorIndex < mappedColors.size()
                    && mappedColors.get(colorIndex).position()
                    <= visiblePosition) {

                ColorStop stop = mappedColors.get(colorIndex);

                if (stop.position() != currentColorPosition
                        || colorIndex == 0) {
                    result.append(stop.code());

                    for (String style : styles) {
                        result.append(style);
                    }

                    currentColorPosition = stop.position();
                }

                colorIndex++;
            }

            result.append(c);

            if (!Character.isWhitespace(c)) {
                visiblePosition++;
            }

            cursor++;
        }

        return result.toString();
    }

    private int countVisible(String text) {
        int count = 0;

        for (int i = 0; i < text.length(); i++) {
            if (!Character.isWhitespace(text.charAt(i))) {
                count++;
            }
        }

        return count;
    }

    private String applyAndColorize(Player player, String text) {
        return MultiPlanet.colorize(
                PlaceholderAPI.setPlaceholders(player, text));
    }
}
