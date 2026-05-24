package it.orionstudios.hooks.tab;

import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import me.neznamy.tab.api.TabAPI;
import me.neznamy.tab.api.placeholder.PlaceholderManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TabTranslator {

    private final MultiPlanet plugin;
    private final DatabaseManager database;
    private final Pattern textPattern;

    public TabTranslator(MultiPlanet plugin, DatabaseManager database) {
        this.plugin = plugin;
        this.database = database;
        this.textPattern = Pattern.compile("(?i)(§[0-9a-fk-orx]|&#[0-9a-f]{6})");
    }

    /**
     * Inizializza l'integrazione con TAB registrando il placeholder unificato
     */
    public void registerExtension() {
        if (!Bukkit.getPluginManager().isPluginEnabled("TAB")) {
            plugin.getLogger().warning("TAB API non trovata! Impossibile tradurre TAB e Scoreboard.");
            return;
        }

        try {
            TabAPI api = TabAPI.getInstance();
            PlaceholderManager pm = api.getPlaceholderManager();

            Method registerMethod = null;
            for (Method m : pm.getClass().getMethods()) {
                if ((m.getName().equals("registerPlayerPlaceholder") || m.getName().equals("registerPlaceholder"))
                        && m.getParameterCount() >= 3) {
                    registerMethod = m;
                    break;
                }
            }

            if (registerMethod == null) {
                plugin.getLogger().severe("Impossibile trovare il metodo di registrazione dei placeholder nell'API di TAB.");
                return;
            }

            // Registriamo lo stesso identico pattern usato dagli ologrammi
            registerMethod.invoke(pm, "%multiplanet_translate_*%", 1000, new java.util.function.BiFunction<Object, Object, String>() {
                @Override
                public String apply(Object tabPlayerObj, Object placeholderObj) {
                    if (tabPlayerObj == null || placeholderObj == null) return "";

                    UUID uuid = extractUUID(tabPlayerObj);
                    if (uuid == null) return "";

                    Player player = Bukkit.getPlayer(uuid);
                    if (player == null) return "";

                    // TAB ci passa l'argomento che ha sostituito l'asterisco (es. "Rank:%" o "Money:%")
                    String originalLine = placeholderObj.toString();

                    // Se TAB per errore include parti del prefisso a causa di codici colore adiacenti, li radiamo al suolo
                    originalLine = originalLine.replaceAll("(?i)^.*multiplanet_translate_", "");

                    // Rimuoviamo la percentuale finale se presente
                    if (originalLine.endsWith("%")) {
                        originalLine = originalLine.substring(0, originalLine.length() - 1);
                    }

                    if (originalLine.isBlank()) return "";

                    // Eseguiamo la traduzione
                    return translateLine(originalLine, uuid);
                }
            });

            plugin.getLogger().info("Integrazione TAB API registrata con successo (Formato unificato: multiplanet_translate_).");

        } catch (Exception e) {
            plugin.getLogger().severe("Errore critico durante l'aggancio alle API di TAB: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private UUID extractUUID(Object tabPlayer) {
        try {
            try {
                Method m = tabPlayer.getClass().getMethod("getTablistId");
                return (UUID) m.invoke(tabPlayer);
            } catch (NoSuchMethodException e) {
                try {
                    Method m = tabPlayer.getClass().getMethod("getUniqueId");
                    return (UUID) m.invoke(tabPlayer);
                } catch (NoSuchMethodException ex) {
                    Method m = tabPlayer.getClass().getMethod("getUniqueId");
                    Object res = m.invoke(tabPlayer);
                    if (res instanceof String) {
                        return UUID.fromString((String) res);
                    }
                }
            }
        } catch (Exception e) {
            try {
                Method m = tabPlayer.getClass().getMethod("getName");
                String name = (String) m.invoke(tabPlayer);
                Player p = Bukkit.getPlayer(name);
                if (p != null) return p.getUniqueId();
            } catch (Exception ignored) {}
        }
        return null;
    }

    public String translateLine(String originalLine, UUID playerUUID) {
        if (originalLine == null || originalLine.isBlank()) {
            return originalLine;
        }

        String targetLang = database.getPlayerLanguage(playerUUID);
        String sourceLang = "en";

        if (sourceLang.equalsIgnoreCase(targetLang)) {
            return originalLine;
        }

        String cleanText = textPattern.matcher(originalLine).replaceAll("").trim();
        if (cleanText.isEmpty() || cleanText.matches("^[\\s_\\-|=+*]*$")) {
            return originalLine;
        }

        try {
            String translatedText = plugin.getTranslationEngine()
                    .translate(sourceLang, targetLang, cleanText)
                    .get(400, TimeUnit.MILLISECONDS);

            Matcher matcher = textPattern.matcher(originalLine);
            StringBuilder colors = new StringBuilder();
            while (matcher.find()) {
                colors.append(matcher.group());
            }

            return colors.toString() + translatedText;

        } catch (Exception e) {
            return originalLine;
        }
    }
}