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
import it.orionstudios.translations.TranslationManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.entity.Player;

public class PacketListener {

    private final MultiPlanet plugin;
    private final DatabaseManager database;
    private final TranslationManager translationManager;
    private final LegacyComponentSerializer legacySerializer = LegacyComponentSerializer.legacySection();

    public PacketListener(MultiPlanet plugin, DatabaseManager dbManager, TranslationManager TManager) {
        this.plugin = plugin;
        this.database = dbManager;
        this.translationManager = TManager;
    }

    public void register() {
        ProtocolLibrary.getProtocolManager().addPacketListener(
                new PacketAdapter(plugin,
                        ListenerPriority.HIGHEST,
                        PacketType.Play.Server.SYSTEM_CHAT,
                        PacketType.Play.Server.CHAT,
                        PacketType.Play.Server.DISGUISED_CHAT
                ) {
                    @Override
                    public void onPacketSending(PacketEvent event) {
                        Player receiver = event.getPlayer();
                        if (receiver == null) return;

                        String targetLang = database.getPlayerLanguage(receiver.getUniqueId());

                        try {
                            PacketContainer packet = event.getPacket();
                            String jsonContent = null;

                            if (event.getPacketType() == PacketType.Play.Server.DISGUISED_CHAT) {
                                WrappedChatComponent wcc = packet.getChatComponents().readSafely(0);
                                if (wcc != null) {
                                    jsonContent = wcc.getJson();
                                }
                            } else {
                                if (packet.getChatComponents().size() > 0) {
                                    WrappedChatComponent wcc = packet.getChatComponents().read(0);
                                    if (wcc != null) jsonContent = wcc.getJson();
                                }
                            }

                            if (jsonContent == null || jsonContent.isEmpty() || jsonContent.equals("{\"text\":\"\"}")) {
                                Object chatModifier = packet.getModifier().read(0);
                                if (chatModifier instanceof WrappedChatComponent wcc) {
                                    jsonContent = wcc.getJson();
                                }
                            }

                            if (jsonContent == null || jsonContent.isEmpty()) return;

                            Component originalComponent = GsonComponentSerializer.gson().deserialize(jsonContent);
                            String legacyText = legacySerializer.serialize(originalComponent);

                            if (legacyText.isBlank() || isTechnical(legacyText)) return;

                            String finalLegacy = null;
                            boolean translated = false;

                            for (Player sender : plugin.getServer().getOnlinePlayers()) {
                                String name = sender.getName();
                                String displayName = legacySerializer.serialize(sender.displayName());

                                String match = null;
                                if (legacyText.contains(displayName)) {
                                    match = displayName;
                                } else if (legacyText.contains(name)) {
                                    match = name;
                                }

                                if (match != null) {
                                    int matchIndex = legacyText.indexOf(match);
                                    int endOfMatch = matchIndex + match.length();
                                    String messagePart = legacyText.substring(endOfMatch);

                                    // Regex migliorata per catturare separatori dei messaggi nativi
                                    String cleanMessage = messagePart.replaceFirst("^[:\\s»>\\-sussurra]+", "").trim();

                                    if (!cleanMessage.isEmpty() && !isTechnical(cleanMessage)) {
                                        String result = ((MultiPlanet)plugin).getTranslationEngine().translate("auto", targetLang, cleanMessage);

                                        if (result != null && !result.equalsIgnoreCase(cleanMessage)) {
                                            if (cleanMessage.contains("[") && cleanMessage.contains("]")) return;

                                            // Ricostruzione precisa del separatore
                                            int sepPos = messagePart.indexOf(cleanMessage);
                                            String separator = messagePart.substring(0, sepPos);

                                            finalLegacy = legacyText.substring(0, endOfMatch) + separator + result;
                                            translated = true;
                                        }
                                    }
                                    break;
                                }
                            }
                            if (!translated) {
                                if (legacyText.contains(":")) {
                                    int lastColon = legacyText.lastIndexOf(":");
                                    String header = legacyText.substring(0, lastColon + 1);
                                    String body = legacyText.substring(lastColon + 1).trim();

                                    if (!body.isEmpty() && !isTechnical(body)) {
                                        String result = ((MultiPlanet)plugin).getTranslationEngine().translate("auto", targetLang, body);
                                        if (result != null && !result.equalsIgnoreCase(body)) {
                                            finalLegacy = header + " " + result;
                                            translated = true;
                                        }
                                    }
                                } else {
                                    String result = ((MultiPlanet)plugin).getTranslationEngine().translate("auto", targetLang, legacyText);
                                    if (result != null && !result.equalsIgnoreCase(legacyText)) {
                                        finalLegacy = result;
                                        translated = true;
                                    }
                                }
                            }
                            if (translated && finalLegacy != null) {
                                Component translatedComponent = legacySerializer.deserialize(finalLegacy);
                                String newJson = GsonComponentSerializer.gson().serialize(translatedComponent);

                                if (packet.getChatComponents().size() > 0) {
                                    packet.getChatComponents().write(0, WrappedChatComponent.fromJson(newJson));
                                } else {
                                    packet.getModifier().write(0, WrappedChatComponent.fromJson(newJson));
                                }
                            }

                        } catch (Exception e) {
                            // Silent Error
                        }
                    }
                }
        );
    }

    private boolean isTechnical(String text) {
        String t = text.toLowerCase();
        if (t.contains("->") || t.contains("da ") || t.contains("to ") || t.contains("whispers") || t.contains("sussurra")) {
            return false;
        }
        return t.startsWith("/") || t.length() < 2;
    }
}