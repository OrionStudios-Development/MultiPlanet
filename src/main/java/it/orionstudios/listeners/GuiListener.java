package it.orionstudios.listeners;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.wrappers.WrappedChatComponent;
import it.orionstudios.MultiPlanet;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import java.util.concurrent.TimeoutException;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class GuiListener implements Listener {

    private final MultiPlanet plugin;
    private final Map<String, String> translationCache = new ConcurrentHashMap<>();
    private final Set<String> pendingTranslations = ConcurrentHashMap.newKeySet();
    private final Pattern TOKEN_PATTERN = Pattern.compile("(%[^%]+%|§[0-9a-fk-orx]|&[0-9a-fk-orx]|&#[a-fA-F0-9]{6})");

    public GuiListener(MultiPlanet plugin) {
        this.plugin = plugin;
        registerListeners();
    }

    private void registerListeners() {
        ProtocolLibrary.getProtocolManager().addPacketListener(
                new PacketAdapter(plugin, ListenerPriority.HIGHEST,
                        PacketType.Play.Server.OPEN_WINDOW,
                        PacketType.Play.Server.SET_SLOT,
                        PacketType.Play.Server.WINDOW_ITEMS) {
                    @Override
                    public void onPacketSending(PacketEvent event) {
                        PacketContainer packet = event.getPacket();
                        Player player = event.getPlayer();

                        if (event.getPacketType() == PacketType.Play.Server.OPEN_WINDOW) {
                            handleTitle(packet, player);
                        } else if (event.getPacketType() == PacketType.Play.Server.SET_SLOT) {
                            ItemStack item = packet.getItemModifier().read(0);
                            if (processItem(player, item)) packet.getItemModifier().write(0, item);
                        } else if (event.getPacketType() == PacketType.Play.Server.WINDOW_ITEMS) {
                            List<ItemStack> items = packet.getItemListModifier().read(0);
                            if (items != null) {
                                boolean changed = false;
                                for (ItemStack item : items) {
                                    if (processItem(player, item)) changed = true;
                                }
                                if (changed) packet.getItemListModifier().write(0, items);
                            }
                        }
                    }
                }
        );
    }

    private boolean processItem(Player player, ItemStack item) {
        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) return false;
        String openInventoryTitle = player.getOpenInventory().getTitle();
        if (isInternalGui(openInventoryTitle)) return false;
        ItemMeta meta = item.getItemMeta();
        boolean modified = false;

        if (meta.hasDisplayName()) {
            String translated = getOrTranslateSynchronous(player, meta.getDisplayName(), 5);
            if (translated != null) {
                meta.setDisplayName(translated);
                modified = true;
            }
        }

        if (meta.hasLore()) {
            List<String> lore = meta.getLore();
            List<String> newLore = new ArrayList<>();
            boolean loreChanged = false;
            for (String line : lore) {
                String translated = getOrTranslateSynchronous(player, line, 2);
                if (translated != null) {
                    newLore.add(translated);
                    loreChanged = true;
                } else {
                    newLore.add(line);
                }
            }
            if (loreChanged) {
                meta.setLore(newLore);
                modified = true;
            }
        }

        if (modified) item.setItemMeta(meta);
        return modified;
    }

    private boolean isInternalGui(String title) {
        if (title == null) return false;
        String strippedTitle = ChatColor.stripColor(title);
        String mainGuiTitle = ChatColor.stripColor(plugin.getMessage("language.gui-title"));
        return strippedTitle.equals(mainGuiTitle) || strippedTitle.startsWith("Confirm:");
    }

    private void handleTitle(PacketContainer packet, Player player) {
        int index = (packet.getChatComponents().size() > 1) ? 1 : 0;
        if (packet.getChatComponents().size() == 0) return;

        WrappedChatComponent wcc = packet.getChatComponents().read(index);
        if (wcc == null) return;

        String rawText = extractRawText(wcc.getJson());
        if (rawText.isEmpty() || isVanillaTitle(rawText) || isInternalGui(rawText)) return;

        String translated = getOrTranslateSynchronous(player, rawText, 50);
        if (translated != null) {
            net.kyori.adventure.text.Component titleComp = getLegacySerializer().deserialize(translated);
            String safeJson = getGsonSerializer().serialize(titleComp);
            packet.getChatComponents().write(index, WrappedChatComponent.fromJson(safeJson));
        }
    }

    private String getOrTranslateSynchronous(Player player, String originalText, int timeoutMs) {
        if (originalText == null || originalText.isEmpty() || originalText.contains("§8§t")) return null;

        String lang = plugin.getDatabaseManager().getPlayerLanguage(player.getUniqueId());

        // Logic Tokenization
        List<String> tokens = new ArrayList<>();
        Matcher matcher = TOKEN_PATTERN.matcher(originalText);
        StringBuilder sb = new StringBuilder();
        int lastEnd = 0, count = 0;
        while (matcher.find()) {
            sb.append(originalText, lastEnd, matcher.start());
            tokens.add(matcher.group());
            sb.append(" MPX").append(count++).append(" ");
            lastEnd = matcher.end();
        }
        sb.append(originalText.substring(lastEnd));
        String textToTranslate = sb.toString().trim();

        if (ChatColor.stripColor(textToTranslate).replace("MPX", "").trim().isEmpty()) return null;
        String cacheKey = lang + ":" + textToTranslate;

        // L1 Cache Check
        if (translationCache.containsKey(cacheKey)) {
            plugin.getAnalyticsManager().logMessage(player.getName(), lang, "GUI", true, true, 1);
            return rebuildText(translationCache.get(cacheKey), tokens);
        }

        if (!pendingTranslations.contains(cacheKey)) {
            pendingTranslations.add(cacheKey);
            long startTime = System.currentTimeMillis();

            CompletableFuture<String> future = plugin.getTranslationEngine().translate("auto", lang, textToTranslate);

            future.thenAccept(translated -> {
                if (translated != null) {
                    translationCache.put(cacheKey, translated);
                    plugin.getAnalyticsManager().logMessage(player.getName(), lang, "GUI", true, false, 0);

                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        if (player.isOnline()) player.updateInventory();
                        pendingTranslations.remove(cacheKey);
                    });
                } else {
                    plugin.getAnalyticsManager().logMessage(player.getName(), lang, "GUI", false, false, 0);
                    plugin.getAnalyticsManager().logError("MP-501", "Errore traduzione asincrona GUI");
                    pendingTranslations.remove(cacheKey);
                }
            });

            try {
                String quickResult = future.get(timeoutMs, TimeUnit.MILLISECONDS);
                if (quickResult != null) return rebuildText(quickResult, tokens);
            } catch (TimeoutException e) {
                plugin.getAnalyticsManager().logError("MP-101", "Timeout GUI: " + timeoutMs + "ms");
            } catch (Exception e) {
                plugin.getAnalyticsManager().logError("MP-401", "Errore GUI: " + e.getMessage());
            }
        }
        return null;
    }

    private String rebuildText(String translated, List<String> tokens) {
        String result = translated;
        for (int i = 0; i < tokens.size(); i++) {
            result = result.replaceAll("(?i)\\s?MPX" + i + "\\s?", Matcher.quoteReplacement(tokens.get(i)));
        }
        return result.trim() + "§8§t";
    }

    private String extractRawText(String json) {
        if (json == null) return "";
        if (json.startsWith("{")) {
            try {
                return getLegacySerializer().serialize(getGsonSerializer().deserialize(json));
            } catch (Exception e) { return json; }
        }
        return json;
    }

    private boolean isVanillaTitle(String text) {
        if (text == null || text.isEmpty()) return true;
        String t = ChatColor.stripColor(text).toLowerCase().trim();
        return t.matches(".*(chest|container|anvil|inventory|barrel|hopper|furnace|crafting|crafter|shulker|enchant|loom|smoker|upgrade|cartography|stonecutter|beacon|lectern|brewing|dispenser|dropper).*") ||
                t.matches(".*(baule|cassa|incudine|inventario|barile|tramoggia|fornace|creazione|crafter).*") ||
                t.equals("repair & name") || t.equals("repair & disenchant");
    }

    private static LegacyComponentSerializer getLegacySerializer() { return LegacyComponentSerializer.legacySection(); }
    private static GsonComponentSerializer getGsonSerializer() { return GsonComponentSerializer.gson(); }
}