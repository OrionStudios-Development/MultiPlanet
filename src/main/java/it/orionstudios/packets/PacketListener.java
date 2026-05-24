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
import it.orionstudios.listeners.ChatTranslator;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class PacketListener {

    private final MultiPlanet plugin;
    private final DatabaseManager database;
    private final LegacyComponentSerializer legacySerializer = LegacyComponentSerializer.legacySection();
    private LuckPerms luckPerms;

    public PacketListener(MultiPlanet plugin, DatabaseManager dbManager) {
        this.plugin = plugin;
        this.database = dbManager;
        if (Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
            this.luckPerms = LuckPermsProvider.get();
        }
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

            // 🛑 LOG DEBUG 1
            plugin.logDebug("[PACKET] Ricevuto: " + legacyText, "DEBUG");

            // FASE 1: Estrazione totale (Conversione in formato printf %d e %s)
            ChatTranslator.TranslationBypass.BypassResult bypass = ChatTranslator.TranslationBypass.stripAll(legacyText, receiver);
            String templateText = bypass.getTemplate();

            // 🛑 LOG DEBUG 2
            plugin.logDebug("[PACKET] Trasformato in: " + templateText, "DEBUG");

            String targetLang = database.getPlayerLanguage(receiver.getUniqueId());
            CompletableFuture<String> future = plugin.getTranslationEngine().translate("auto", targetLang, templateText);

            try {
                String translatedTemplate = future.get(1500, TimeUnit.MILLISECONDS);

                if (translatedTemplate != null && !translatedTemplate.equalsIgnoreCase(templateText)) {

                    // FASE 2: Ripristino nativo tramite String.format() di Java
                    String finalMessage = ChatTranslator.TranslationBypass.restoreAll(translatedTemplate, bypass.getExtractedArgs());

                    // 🛑 LOG DEBUG 3
                    plugin.logDebug("[PACKET] Tradotto e inviato a [" + receiver.getName() + "]: " + finalMessage, "DEBUG");

                    Component translatedComponent = legacySerializer.deserialize(finalMessage);
                    setJsonInPacket(packet, GsonComponentSerializer.gson().serialize(translatedComponent));
                    plugin.getAnalyticsManager().logMessage(receiver.getName(), targetLang, "CHAT", true, false, 0);
                } else {
                    String finalMessage = ChatTranslator.TranslationBypass.restoreAll(templateText, bypass.getExtractedArgs());
                    plugin.logDebug("[PACKET] Nessuna traduzione necessaria per [" + receiver.getName() + "]: " + finalMessage, "DEBUG");
                    plugin.getAnalyticsManager().logMessage(receiver.getName(), targetLang, "CHAT", false, false, 0);
                }
            } catch (TimeoutException e) {
                plugin.logDebug("[PACKET] Timeout API per " + receiver.getName() + " sul messaggio: " + templateText, "DEBUG");
                plugin.getAnalyticsManager().logMessage(receiver.getName(), targetLang, "CHAT", false, false, 0);
            }
        } catch (Exception e) {
            plugin.logDebug("[PACKET] Errore Critico: " + e.getMessage(), "DEBUG");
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