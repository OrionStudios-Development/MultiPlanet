package it.orionstudios.listeners;

import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.translations.TranslationManager;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import me.clip.placeholderapi.PlaceholderAPI;

import java.util.HashSet;
import java.util.Set;

public class ChatTranslator implements Listener {

    private final MultiPlanet plugin;
    private final TranslationManager translationManager;
    private DatabaseManager database;

    public ChatTranslator(MultiPlanet plugin, TranslationManager translationManager, DatabaseManager dbManager) {
        this.plugin = plugin;
        this.translationManager = translationManager;
        this.database = dbManager;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player sender = event.getPlayer();
        String senderLang = database.getPlayerLanguage(sender.getUniqueId());
        String text = PlainTextComponentSerializer.plainText().serialize(event.message());

        // Debug registrazione
        String msgId = translationManager.addMessage(text, senderLang);
        plugin.logDebug("CHAT: Registrato messaggio da " + sender.getName() + " (ID: " + msgId + ")");

        String placeholder = "%multiplanet_msg_" + msgId + "%";

        if (plugin.getConfig().getBoolean("chat.use-internal-renderer", true)) {
            event.renderer((source, sourceDisplayName, message, viewer) -> {
                if (viewer instanceof Player playerViewer) {
                    plugin.logDebug("RENDERER: Elaborazione per " + playerViewer.getName());
                    String resolvedText = PlaceholderAPI.setPlaceholders(playerViewer, placeholder);

                    return Component.text()
                            .append(sourceDisplayName)
                            .append(Component.text(": "))
                            .append(Component.text(resolvedText))
                            .build();
                }
                return Component.text().append(sourceDisplayName).append(Component.text(": ")).append(message).build();
            });
        } else {
            plugin.logDebug("CHAT: Renderer interno disabilitato, invio placeholder.");
            event.message(Component.text(placeholder));
        }
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChatPreFetch(AsyncChatEvent event) {
        String text = PlainTextComponentSerializer.plainText().serialize(event.message());
        Set<String> activeLangs = new HashSet<>();
        for (Player p : org.bukkit.Bukkit.getOnlinePlayers()) {
            activeLangs.add(database.getPlayerLanguage(p.getUniqueId()));
        }
        for (String lang : activeLangs) {
            plugin.getTranslationEngine().translate("auto", lang, text);
        }
    }
}