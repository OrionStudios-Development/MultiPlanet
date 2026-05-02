package it.orionstudios.packets;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.wrappers.WrappedChatComponent;
import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.entity.Player;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class PacketListener {

    private final MultiPlanet plugin;
    private final DatabaseManager database;
    private final LegacyComponentSerializer legacySerializer = LegacyComponentSerializer.legacySection();

    public PacketListener(MultiPlanet plugin, DatabaseManager dbManager) {
        this.plugin = plugin;
        this.database = dbManager;
    }

    public void register() {
        PacketAdapter chatAdapter = new PacketAdapter(plugin, ListenerPriority.HIGHEST,
                PacketType.Play.Server.SYSTEM_CHAT,
                PacketType.Play.Server.CHAT,
                PacketType.Play.Server.DISGUISED_CHAT) {

            @Override
            public void onPacketSending(PacketEvent event) {
                processPacket(event);
            }
        };

        PacketAdapter commandAnalyzer = new PacketAdapter(plugin, ListenerPriority.MONITOR,
                PacketType.Play.Client.CHAT,
                PacketType.Play.Client.CHAT_COMMAND) {

            @Override
            public void onPacketReceiving(PacketEvent event) {
                // Incremento traffico generico per statistiche thread/carico
                ((MultiPlanet)plugin).getTranslationEngine().incrementTrafficCount();
            }
        };

        ProtocolLibrary.getProtocolManager().getAsynchronousManager().registerAsyncHandler(chatAdapter).start();
        ProtocolLibrary.getProtocolManager().getAsynchronousManager().registerAsyncHandler(commandAnalyzer).start();
    }

    private void processPacket(PacketEvent event) {
        Player receiver = event.getPlayer();
        if (receiver == null) return;

        PacketContainer packet = event.getPacket();
        String json = getJsonFromPacket(packet);

        if (json == null || json.isEmpty() || json.equals("{\"text\":\"\"}")) return;

        try {
            Component originalComponent = GsonComponentSerializer.gson().deserialize(json);
            String legacyText = legacySerializer.serialize(originalComponent);

            if (legacyText.isBlank() || isTechnical(legacyText)) return;

            if (legacyText.contains("multiplanet_msg_")) return;

            plugin.logDebug("PACKET: Intercettato pacchetto per " + receiver.getName() + ": " + legacyText);

            String targetLang = database.getPlayerLanguage(receiver.getUniqueId());
            CompletableFuture<String> future = plugin.getTranslationEngine().translate("auto", targetLang, legacyText);

            try {
                String translated = future.get(1500, TimeUnit.MILLISECONDS);

                if (translated != null && !translated.equalsIgnoreCase(legacyText)) {
                    plugin.logDebug("PACKET: Tradotto con successo per " + receiver.getName());
                    Component translatedComponent = legacySerializer.deserialize(translated);
                    setJsonInPacket(packet, GsonComponentSerializer.gson().serialize(translatedComponent));
                    plugin.getAnalyticsManager().logMessage(receiver.getName(), targetLang, "CHAT", true, false, 0);
                } else {
                    plugin.logDebug("PACKET: Nessuna traduzione necessaria per " + legacyText);
                    plugin.getAnalyticsManager().logMessage(receiver.getName(), targetLang, "CHAT", false, false, 0);
                }
            } catch (TimeoutException e) {
                plugin.logDebug("PACKET: Timeout API per " + receiver.getName());
                plugin.getAnalyticsManager().logMessage(receiver.getName(), targetLang, "CHAT", false, false, 0);
            }
        } catch (Exception e) {
            plugin.logDebug("PACKET: Errore critico: " + e.getMessage());
        }
    }

    private String getJsonFromPacket(PacketContainer packet) {
        if (packet.getChatComponents().size() > 0) {
            WrappedChatComponent wcc = packet.getChatComponents().read(0);
            return wcc != null ? wcc.getJson() : null;
        }
        try {
            Object chatModifier = packet.getModifier().read(0);
            if (chatModifier instanceof WrappedChatComponent wcc) {
                return wcc.getJson();
            }
        } catch (Exception ignored) {}

        return null;
    }

    private void setJsonInPacket(PacketContainer packet, String json) {
        WrappedChatComponent wcc = WrappedChatComponent.fromJson(json);
        if (packet.getChatComponents().size() > 0) {
            packet.getChatComponents().write(0, wcc);
        } else {
            try {
                packet.getModifier().write(0, wcc);
            } catch (Exception ignored) {}
        }
    }

    private boolean isTechnical(String text) {
        return text.startsWith("/") || text.matches("^[0-9]+$");
    }
}