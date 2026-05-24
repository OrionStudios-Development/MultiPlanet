package it.orionstudios.listeners;

import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.translations.TranslationManager;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import me.clip.placeholderapi.PlaceholderAPI;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ChatTranslator implements Listener {

    private final MultiPlanet plugin;
    private final TranslationManager translationManager;
    private final DatabaseManager database;
    private LuckPerms luckPerms;

    public ChatTranslator(MultiPlanet plugin, TranslationManager translationManager, DatabaseManager dbManager) {
        this.plugin = plugin;
        this.translationManager = translationManager;
        this.database = dbManager;
        if (Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
            this.luckPerms = LuckPermsProvider.get();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player sender = event.getPlayer();
        String senderLang = database.getPlayerLanguage(sender.getUniqueId());
        String text = PlainTextComponentSerializer.plainText().serialize(event.message());

        // Isolamento posizionale per la chat nativa
        TranslationBypass.BypassResult bypass = TranslationBypass.stripAll(text, sender);
        String templateText = bypass.getTemplate();

        String msgId = translationManager.addMessage(templateText, senderLang);
        plugin.logDebug("CHAT: Registrato ID: " + msgId + " | Template: " + templateText, "DEBUG");

        String placeholder = "%multiplanet_msg_" + msgId + "%";

        if (plugin.getConfig().getBoolean("chat.use-internal-renderer", true)) {
            event.renderer((source, sourceDisplayName, message, viewer) -> {
                if (viewer instanceof Player playerViewer) {
                    String resolvedTemplate = PlaceholderAPI.setPlaceholders(playerViewer, placeholder);
                    String finalMessage = TranslationBypass.restoreAll(resolvedTemplate, bypass.getExtractedArgs());

                    return Component.text()
                            .append(sourceDisplayName)
                            .append(Component.text(": "))
                            .append(Component.text(finalMessage))
                            .build();
                }
                return Component.text().append(sourceDisplayName).append(Component.text(": ")).append(message).build();
            });
        } else {
            event.message(Component.text(placeholder));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChatPreFetch(AsyncChatEvent event) {
        Player sender = event.getPlayer();
        String senderLang = database.getPlayerLanguage(sender.getUniqueId());

        String text = PlainTextComponentSerializer.plainText().serialize(event.message());
        TranslationBypass.BypassResult bypass = TranslationBypass.stripAll(text, sender);
        String templateText = bypass.getTemplate();

        Set<String> activeLangs = new HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            activeLangs.add(database.getPlayerLanguage(p.getUniqueId()));
        }
        for (String lang : activeLangs) {
            plugin.getTranslationEngine().translate(senderLang, lang, templateText);
        }
    }
    // ========================================================
    // UTILITY DI BYPASS CORRETTA E OTTIMIZZATA
    // ========================================================
    public static class TranslationBypass {

        // Cerca prefissi chat generici stabili SOLO se la stringa contiene i caratteri di split
        private static final Pattern CHAT_HEADER_PATTERN = Pattern.compile("^([^»:]*?\\b[A-Za-z0-9_]{3,16}\\b[^»:]*?\\s*[»:]\\s*)");

        // Identifica URL web completi in modo che non vengano distrutti o tradotti
        private static final Pattern URL_PATTERN = Pattern.compile("https?://[^\\s]+");

        // Trova i numeri reali ma SOLO se non fanno parte di codici colore o formattazioni hex
        private static final Pattern SAFE_NUMBER_PATTERN = Pattern.compile("(?<!§|&|\\d)\\b\\d+([.,]\\d+)*\\b");

        public static class BypassResult {
            private final String template;
            private final List<String> extractedArgs;

            public BypassResult(String template, List<String> extractedArgs) {
                this.template = template;
                this.extractedArgs = extractedArgs;
            }

            public String getTemplate() { return template; }
            public List<String> getExtractedArgs() { return extractedArgs; }
        }

        public static BypassResult stripAll(String input, Player sender) {
            if (input == null || input.isEmpty()) {
                return new BypassResult("", new ArrayList<>());
            }

            // Ignoriamo i messaggi già elaborati
            if (input.contains("%multiplanet_msg_") || input.contains("$s")) {
                return new BypassResult(input, new ArrayList<>());
            }

            List<String> extractedArgs = new ArrayList<>();
            StringBuilder templateBuilder = new StringBuilder();

            int lastIndex = 0;
            int argIndex = 1;

            // FIX: Controlliamo l'header SOLO se nel testo sono presenti i separatori storici della chat.
            // Se l'utente scrive solo "SI" o "OK", questo blocco viene saltato intelligentemente.
            if (input.contains("»") || input.contains(":")) {
                Matcher headerMatcher = CHAT_HEADER_PATTERN.matcher(input);
                if (headerMatcher.find() && headerMatcher.start() == 0) {
                    String header = headerMatcher.group(1);
                    if (!header.contains("http")) {
                        extractedArgs.add(header);
                        templateBuilder.append("%").append(argIndex).append("$s");
                        argIndex++;
                        lastIndex = headerMatcher.end();
                    }
                }
            }

            // Elaborazione lineare del resto del testo (o di tutto il testo se non c'era l'header)
            String remainingText = input.substring(lastIndex);
            Matcher mainMatcher = Pattern.compile("(" + URL_PATTERN.pattern() + ")|(" + SAFE_NUMBER_PATTERN.pattern() + ")").matcher(remainingText);

            int remainingLastIndex = 0;
            StringBuilder remainingBuilder = new StringBuilder();

            while (mainMatcher.find()) {
                // Prende il testo normale prima del match (le parole vere e proprie)
                remainingBuilder.append(remainingText, remainingLastIndex, mainMatcher.start());

                String match = mainMatcher.group();
                extractedArgs.add(match);

                remainingBuilder.append("%").append(argIndex).append("$s");
                argIndex++;

                remainingLastIndex = mainMatcher.end();
            }

            remainingBuilder.append(remainingText.substring(remainingLastIndex));
            templateBuilder.append(remainingBuilder);

            return new BypassResult(templateBuilder.toString(), extractedArgs);
        }

        public static String restoreAll(String template, List<String> args) {
            if (template == null) return null;
            if (args == null || args.isEmpty()) return template;

            String result = template;
            for (int i = 1; i <= args.size(); i++) {
                result = result.replace("%" + i + "$s", args.get(i - 1));
            }
            return result;
        }
    }
}