package it.orionstudios.placeholders;

import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.translations.TranslationManager;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

public class MultiPlanetExpansion extends PlaceholderExpansion {

    private final MultiPlanet plugin;
    private final TranslationManager translationManager;
    private final DatabaseManager database;

    public MultiPlanetExpansion(MultiPlanet plugin, TranslationManager translationManager, DatabaseManager dbManager) {
        this.plugin = plugin;
        this.translationManager = translationManager;
        this.database = dbManager;
    }

    @Override
    public @NotNull String getIdentifier() { return "multiplanet"; }
    @Override
    public @NotNull String getAuthor() { return "MultiPlanet"; }
    @Override
    public @NotNull String getVersion() { return "1.1.0"; }
    @Override
    public boolean persist() { return true; }

    @Override
    public String onPlaceholderRequest(Player player, @NotNull String params) {
        if (player == null) return "";

        // 1. Messaggi tradotti: %multiplanet_msg_ID%
        if (params.startsWith("msg_")) {
            String id = params.replace("msg_", "");
            String targetLang = database.getPlayerLanguage(player.getUniqueId());
            return translationManager.getTranslatedMessage(id, targetLang);
        }

        if (params.startsWith("translate_")) {
            String rawText = params.substring("translate_".length());
            String targetLang = database.getPlayerLanguage(player.getUniqueId());
            boolean wasSmallCaps = isSmallCaps(rawText);
            String normalized = normalizeSmallCaps(rawText);

            // 1. Estraiamo i colori dal testo normalizzato completo
            List<ColorAnchor> anchors = extractColorAnchors(normalized);

            // 2. Rimuoviamo i codici colore per la traduzione
            String cleanText = normalized.replaceAll("(&#[a-fA-F0-9]{6}|&[0-9a-fk-orx])", "");

            // 3. Dividiamo il testo e traduciamo SOLO le parti non-placeholder
            // Usiamo il lookahead/lookbehind per mantenere i delimitatori ___ nello split
            String[] tokens = cleanText.split("(?<=___)|(?=___)");
            StringBuilder finalTextBuilder = new StringBuilder();
            boolean inPlaceholder = false;

            for (String token : tokens) {
                if (token.equals("___")) {
                    inPlaceholder = !inPlaceholder;
                    finalTextBuilder.append("%"); // Lo trasformiamo già nel % finale per PAPI
                    continue;
                }

                if (inPlaceholder) {
                    // È un placeholder! Lo teniamo esattamente com'è, senza tradurlo
                    finalTextBuilder.append(token);
                } else {
                    // È testo normale! Lo mandiamo al traduttore asincrono
                    if (!token.trim().isEmpty()) {
                        java.util.concurrent.CompletableFuture<String> future =
                                plugin.getTranslationEngine().translate("auto", targetLang, token);

                        if (!future.isDone()) {
                            // Se il motore non ha ancora la traduzione in cache, per ora usiamo il testo originale
                            finalTextBuilder.append(token);
                        } else {
                            finalTextBuilder.append(future.join());
                        }
                    } else {
                        finalTextBuilder.append(token); // Mantiene spazi vuoti o punteggiatura tra i placeholder
                    }
                }
            }

            String readyForPapi = finalTextBuilder.toString();

            // 4. Applichiamo SmallCaps se necessario
            if (wasSmallCaps) {
                readyForPapi = convertToSmallCaps(readyForPapi);
            }

            // 5. Riapplichiamo i colori e formattiamo con PAPI
            String coloredResult = reapplyColors(readyForPapi, anchors);
            return MultiPlanet.colorize(me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player, coloredResult));
        }

        // 2. Lingua di chi guarda (il player del placeholder): %multiplanet_viewer_language%
        if (params.equals("viewer_language")) {
            return database.getPlayerLanguage(player.getUniqueId()).toUpperCase();
        }

        // 3. Lingua di chi invia: %multiplanet_sender_language%
        // Nota: Questo funziona bene se usato in contesti dove PAPI sa chi è il sender (es. Chat)
        if (params.equals("sender_language")) {
            return database.getPlayerLanguage(player.getUniqueId()).toUpperCase();
        }

        // 4. Lingua più usata nel server: %multiplanet_most_used_language%
        if (params.equals("most_used_language")) {
            return database.getMostUsedLanguage().toUpperCase();
        }

        // 5. Percentuali o conteggi per lingua: %multiplanet_language_it% etc.
        if (params.equals("language_it")) {
            return String.valueOf(database.getLanguageCount("it"));
        }
        if (params.equals("language_en")) {
            return String.valueOf(database.getLanguageCount("en"));
        }
        if (params.equals("language_es")) {
            return String.valueOf(database.getLanguageCount("es"));
        }

        return null;
    }

    private static class ColorAnchor {
        String code;
        double positionPercent;
        ColorAnchor(String code, double pos) { this.code = code; this.positionPercent = pos; }
    }

    private List<ColorAnchor> extractColorAnchors(String text) {
        List<ColorAnchor> anchors = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(&#[a-fA-F0-9]{6}|&[0-9a-fk-orx])").matcher(text);
        int totalLen = text.replaceAll("(&#[a-fA-F0-9]{6}|&[0-9a-fk-orx])", "").length();
        int currentOffset = 0;

        while (m.find()) {
            double pos = totalLen > 0 ? (double) currentOffset / totalLen : 0;
            anchors.add(new ColorAnchor(m.group(), pos));
        }
        return anchors;
    }

    private String reapplyColors(String text, List<ColorAnchor> anchors) {
        if (anchors.isEmpty()) return text;
        StringBuilder sb = new StringBuilder();
        int textLen = text.length();

        for (int i = 0; i < textLen; i++) {
            double currentPos = (double) i / textLen;
            // Troviamo il colore più vicino a questa posizione
            for (ColorAnchor anchor : anchors) {
                if (Math.abs(anchor.positionPercent - currentPos) < (1.0 / textLen)) {
                    sb.append(anchor.code);
                }
            }
            sb.append(text.charAt(i));
        }
        return sb.toString();
    }

    private boolean isSmallCaps(String input) {
        // Se contiene almeno 3 caratteri small caps, assumiamo che lo sia
        int count = 0;
        String smallCaps = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";
        for (char c : input.toCharArray()) {
            if (smallCaps.indexOf(c) != -1) count++;
        }
        return count > 3;
    }

    private String convertToSmallCaps(String input) {
        String normal    = "abcdefghijklmnopqrstuvwxyz";
        String smallCaps = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";
        StringBuilder sb = new StringBuilder();
        for (char c : input.toLowerCase().toCharArray()) {
            int index = normal.indexOf(c);
            if (index != -1) sb.append(smallCaps.charAt(index));
            else sb.append(c);
        }
        return sb.toString();
    }

    private String normalizeSmallCaps(String input) {
        String smallCaps = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";
        String normal    = "abcdefghijklmnopqrstuvwxyz";
        StringBuilder sb = new StringBuilder();
        for (char c : input.toCharArray()) {
            int index = smallCaps.indexOf(c);
            if (index != -1) sb.append(normal.charAt(index));
            else sb.append(c);
        }
        return sb.toString();
    }
}