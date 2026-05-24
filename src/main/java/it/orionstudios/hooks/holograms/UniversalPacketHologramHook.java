package it.orionstudios.hooks.holograms;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.wrappers.WrappedChatComponent;
import com.comphenix.protocol.wrappers.WrappedDataValue;
import com.comphenix.protocol.wrappers.WrappedWatchableObject;
import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import me.clip.placeholderapi.PlaceholderAPI;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class UniversalPacketHologramHook implements HologramHook {

    private final MultiPlanet plugin;
    private final DatabaseManager database;
    private final LegacyComponentSerializer legacySerializer = LegacyComponentSerializer.legacySection();
    private boolean isRegistered = false;

    public UniversalPacketHologramHook(MultiPlanet plugin, DatabaseManager database) {
        this.plugin = plugin;
        this.database = database;
    }

    @Override
    public String getPluginName() {
        return "UniversalPacketHolograms";
    }

    @Override
    public boolean isAvailable() {
        return Bukkit.getPluginManager().isPluginEnabled("ProtocolLib");
    }

    @Override
    public void patchHolograms(Player player) {
        if (isRegistered) return;

        // Ascoltiamo in modo SINCRONO per catturare i pacchetti fake generati istantaneamente da ExcellentCrates
        ProtocolLibrary.getProtocolManager().addPacketListener(new PacketAdapter(plugin, ListenerPriority.HIGHEST,
                PacketType.Play.Server.ENTITY_METADATA) {

            @Override
            public void onPacketSending(PacketEvent event) {
                Player receiver = event.getPlayer();
                if (receiver == null) return;

                PacketContainer packet = event.getPacket();
                String targetLang = database.getPlayerLanguage(receiver.getUniqueId());
                int entityId = packet.getIntegers().size() > 0 ? packet.getIntegers().read(0) : -1;

                // 1. GESTIONE DATA VALUES (Minecraft moderno, usato da ExcellentCrates in 1.19.4+)
                if (packet.getDataValueCollectionModifier().size() > 0) {
                    List<WrappedDataValue> dataValues = packet.getDataValueCollectionModifier().read(0);
                    if (dataValues == null) return;

                    List<WrappedDataValue> updatedValues = new ArrayList<>();
                    boolean modified = false;

                    for (WrappedDataValue value : dataValues) {
                        // Il TextDisplay di ExcellentCrates usa l'index 23 per il testo del componente visivo
                        if (value.getIndex() == 23) {
                            Object rawValue = value.getValue();
                            String detectedText = extractTextFromComponent(rawValue);

                            if (detectedText != null && !detectedText.isBlank() && !isTechnicalOrCommand(detectedText)) {
                                String translatedText = processTranslationLifecycle(detectedText, receiver, targetLang, entityId);
                                if (translatedText != null) {
                                    value.setValue(injectNewComponent(rawValue, translatedText));
                                    modified = true;
                                }
                            }
                        }
                        updatedValues.add(value);
                    }
                    if (modified) {
                        packet.getDataValueCollectionModifier().write(0, updatedValues);
                    }
                }

                // 2. FALLBACK WATCHABLE OBJECTS (Per compatibilità con altri plugin di ologrammi legacy/ArmorStand)
                else if (packet.getWatchableCollectionModifier().size() > 0) {
                    List<WrappedWatchableObject> watchableObjects = packet.getWatchableCollectionModifier().read(0);
                    if (watchableObjects == null) return;

                    for (WrappedWatchableObject watchable : watchableObjects) {
                        if (watchable.getIndex() == 23 || watchable.getIndex() == 2) { // 2 è il CustomName di entità standard
                            Object rawValue = watchable.getValue();
                            String detectedText = extractTextFromComponent(rawValue);

                            if (detectedText != null && !detectedText.isBlank() && !isTechnicalOrCommand(detectedText)) {
                                String translatedText = processTranslationLifecycle(detectedText, receiver, targetLang, entityId);
                                if (translatedText != null) {
                                    watchable.setValue(injectNewComponent(rawValue, translatedText));
                                }
                            }
                        }
                    }
                }
            }
        });

        isRegistered = true;
        plugin.logDebug("Universal Packet Holograms Injector per ExcellentCrates attivato.", "DEBUG");
    }

    private String extractTextFromComponent(Object rawValue) {
        if (rawValue == null) return null;

        // Scompatta l'Optional se presente (i TextDisplay avvolgono spesso i componenti in Optional)
        if (rawValue instanceof Optional<?> opt) {
            if (opt.isEmpty()) return null;
            rawValue = opt.get();
        }

        if (rawValue instanceof String str) {
            return str;
        }

        try {
            // Ottiene la struttura JSON nativa del pacchetto generato da NightMessage.asJson()
            String json = WrappedChatComponent.fromHandle(rawValue).getJson();
            Component component = GsonComponentSerializer.gson().deserialize(json);
            return legacySerializer.serialize(component);
        } catch (Exception ignored) {}

        return null;
    }

    private Object injectNewComponent(Object originalRaw, String translatedText) {
        boolean wasOptional = originalRaw instanceof Optional;
        Object innerValue = wasOptional ? ((Optional<?>) originalRaw).orElse(null) : originalRaw;

        if (innerValue == null) return originalRaw;

        Object updatedValue;
        if (innerValue instanceof String) {
            updatedValue = translatedText;
        } else {
            // Ricostruisce il componente preservando i colori e lo reinstalla sotto forma di Handle per ProtocolLib
            Component comp = legacySerializer.deserialize(translatedText);
            String json = GsonComponentSerializer.gson().serialize(comp);
            updatedValue = WrappedChatComponent.fromJson(json).getHandle();
        }

        return wasOptional ? Optional.of(updatedValue) : updatedValue;
    }

    private String processTranslationLifecycle(String legacyText, Player receiver, String targetLang, int entityId) {
        if (legacyText.contains("multiplanet_msg_")) return null;

        plugin.logDebug("[UNIV-HOLO] PACCHETTO ECCELLENT-CRATES INTERCETTATO -> ID Entità: " + entityId + " | Contenuto: " + legacyText, "DEBUG");

        // Forza il parsing finale di PlaceholderAPI prima dell'invio all'AI
        String parsedText = PlaceholderAPI.setPlaceholders(receiver, legacyText);

        Matcher matcher = Pattern.compile("%([^%]+)%").matcher(parsedText);
        StringBuffer sb = new StringBuffer();
        List<String> protectedPlaceholders = new ArrayList<>();

        while (matcher.find()) {
            protectedPlaceholders.add("%" + matcher.group(1) + "%");
            matcher.appendReplacement(sb, "%s");
        }
        matcher.appendTail(sb);
        String cleanTextForAI = sb.toString();

        // Evita di inviare stringhe vuote o composte solo da formattazioni cromatiche HEX
        if (cleanTextForAI.replaceAll("(&#[a-fA-F0-9]{6}|&[0-9a-fk-orx\\s])", "").isBlank()) {
            return parsedText;
        }

        CompletableFuture<String> future = plugin.getTranslationEngine().translate("auto", targetLang, cleanTextForAI);

        try {
            // Timeout settato a 180ms per non causare micro-stuttering sul Thread Principale.
            // Se scatta il timeout, l'utente vede la lingua originale al primo caricamento, ma l'AI memorizzerà in cache la traduzione per i tick successivi
            String translatedTemplate = future.get(180, TimeUnit.MILLISECONDS);
            if (translatedTemplate == null) return null;

            String restoredText;
            if (!protectedPlaceholders.isEmpty()) {
                try {
                    restoredText = String.format(translatedTemplate, protectedPlaceholders.toArray());
                } catch (Exception e) {
                    restoredText = translatedTemplate;
                    for (String placeholder : protectedPlaceholders) {
                        restoredText = restoredText.replaceFirst("%s", Matcher.quoteReplacement(placeholder));
                    }
                }
            } else {
                restoredText = translatedTemplate;
            }

            restoredText = PlaceholderAPI.setPlaceholders(receiver, restoredText);
            plugin.logDebug("[UNIV-HOLO] Traduzione Iniettata nel TextDisplay -> " + restoredText, "DEBUG");
            return restoredText;

        } catch (TimeoutException e) {
            return null; // Fallback istantaneo in lingua originale per preservare i TPS
        } catch (Exception e) {
            return null;
        }
    }

    private boolean isTechnicalOrCommand(String text) {
        return text.startsWith("/") || text.matches("^[0-9]+$") || text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false") || text.length() < 2;
    }
}