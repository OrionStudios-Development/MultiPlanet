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
        String msgId = translationManager.addMessage(text, senderLang);
        String placeholder = "%multiplanet_msg_" + msgId + "%";
        if (plugin.getConfig().getBoolean("chat.use-internal-renderer", true)) {

            // Impostiamo il renderer personalizzato
            event.renderer((source, sourceDisplayName, message, viewer) -> {
                if (viewer instanceof Player playerViewer) {
                    // Risolviamo il placeholder specificamente per chi sta leggendo (viewer)
                    String resolvedText = PlaceholderAPI.setPlaceholders(playerViewer, placeholder);

                    // Costruiamo il componente finale: <Nome> MessaggioTradotto
                    return Component.text()
                            .append(sourceDisplayName)
                            .append(Component.text(": "))
                            .append(Component.text(resolvedText))
                            .build();
                }
                // Fallback per la console o altri viewer non-player
                return Component.text().append(sourceDisplayName).append(Component.text(": ")).append(message).build();
            });

        } else {
            // Se il renderer interno è spento, inviamo solo il placeholder
            // e speriamo che un plugin esterno (LPC, Essentials) lo traduca.
            event.message(Component.text(placeholder));
        }
    }
}