package it.orionstudios.hooks.tab;

import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.utils.ColorFormatter;
import it.orionstudios.utils.PluginNameProtector;
import me.neznamy.tab.api.TabAPI;
import me.neznamy.tab.api.placeholder.PlaceholderManager;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;

import java.util.Locale;
import java.util.UUID;

public class TabTranslator {
    private final MultiPlanet plugin;
    private final DatabaseManager database;
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();

    public TabTranslator(MultiPlanet plugin, DatabaseManager database) {
        this.plugin = plugin;
        this.database = database;
    }

    public void registerExtension() {
        if (!Bukkit.getPluginManager().isPluginEnabled("TAB")) {
            plugin.getLogger().warning("TAB API not found! Unable to translate TAB and Scoreboard.");
            return;
        }
        try {
            PlaceholderManager pm = TabAPI.getInstance().getPlaceholderManager();
            if (pm == null) {
                plugin.getLogger().severe("Unable to obtain TAB PlaceholderManager.");
                return;
            }
            plugin.getLogger().info("TAB integration available through PlaceholderAPI: %multiplanet_tabtranslate_<text>%");
        } catch (Exception e) {
            plugin.getLogger().severe("Error while hooking into TAB API: " + e.getMessage());
        }
    }

    public String translateLine(String originalLine, UUID playerUUID) {
        if (originalLine == null || originalLine.isBlank() || playerUUID == null) return originalLine;
        String targetLang = database.getPlayerLanguageCached(playerUUID);
        if (targetLang == null || targetLang.isBlank() || targetLang.equalsIgnoreCase("auto")) return originalLine;
        targetLang = targetLang.toLowerCase(Locale.ROOT);
        String normalized = LEGACY.serialize(ColorFormatter.format(originalLine));
        String plainText = ColorFormatter.strip(originalLine);
        if (plainText == null || plainText.isBlank() || !plainText.matches("(?s).*\\p{L}{2,}.*")) return originalLine;

        try {
            PluginNameProtector.ProtectedText protectedText = PluginNameProtector.protect(plainText);
            String translated = plugin.getTranslationEngine().translateSync("en", targetLang, protectedText.text());
            if (translated == null || translated.equals(protectedText.text())) return originalLine;
            String restored = protectedText.restore(translated);
            if (restored == null || restored.isBlank()) return originalLine;
            String colorPrefix = extractLeadingColors(normalized);
            return colorPrefix + restored;
        } catch (Exception e) {
            plugin.logDebug("TAB translation: " + e.getMessage(), "TRANSLATION");
            return originalLine;
        }
    }

    private static String extractLeadingColors(String text) {
        StringBuilder colors = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            if (text.charAt(i) != '§') break;
            if (i + 1 < text.length() && Character.toLowerCase(text.charAt(i + 1)) == 'x') {
                if (i + 14 <= text.length()) {
                    colors.append(text, i, i + 14);
                    i += 14;
                } else break;
            } else if (i + 1 < text.length()) {
                colors.append(text, i, i + 2);
                i += 2;
            } else break;
        }
        return colors.toString();
    }
}
