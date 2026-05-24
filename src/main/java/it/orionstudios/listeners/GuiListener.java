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
    private int lastBypassWordsHash = 0;

    private final Pattern PLACEHOLDER_PATTERN = Pattern.compile("(%[^%]+%|&#[a-fA-F0-9]{6})");
    private final Pattern VANILLA_COLOR_PATTERN = Pattern.compile("§([0-9a-fk-orx])");
    private final Pattern LEADING_SPACES_PATTERN = Pattern.compile("^([\\s\\u00A0]+)");
    private final Pattern STRIP_ALL_COLORS_PATTERN = Pattern.compile("(?i)§[0-9a-fk-orx]|§x(§[0-9a-f]){6}");
    private final Pattern BPS_DECODE_PATTERN = Pattern.compile("<span\\s+translate=\"no\">_BPS_(\\d+)_<\\/span>", Pattern.CASE_INSENSITIVE);

    private static final String NORMAL_ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final String SMALL_CAPS_ALPHABET = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";
    private static final Map<Character, Character> TO_NORMAL = new HashMap<>();
    private static final Map<Character, Character> TO_SMALL_CAPS = new HashMap<>();

    static {
        for (int i = 0; i < NORMAL_ALPHABET.length(); i++) {
            char normal = NORMAL_ALPHABET.charAt(i);
            char small = SMALL_CAPS_ALPHABET.charAt(i);
            TO_NORMAL.put(small, Character.toLowerCase(normal));
            TO_SMALL_CAPS.put(Character.toLowerCase(normal), small);
            TO_SMALL_CAPS.put(Character.toUpperCase(normal), small);
        }
    }

    public GuiListener(MultiPlanet plugin) {
        this.plugin = plugin;
        updateBypassHash();
        registerListeners();
    }

    /**
     * Svuota completamente la cache delle traduzioni e aggiorna lo stato delle parole bypass.
     * Va chiamato nel metodo di reload del tuo plugin (es. nel comando /multiplanet reload o simili).
     */
    public void clearCache() {
        this.translationCache.clear();
        this.pendingTranslations.clear();
        updateBypassHash();
    }

    /**
     * Calcola e aggiorna l'hashcode della lista attuale di parole bypass.
     */
    private void updateBypassHash() {
        List<String> bypassWords = plugin.getConfig().getStringList("bypass_words");
        this.lastBypassWordsHash = bypassWords != null ? bypassWords.hashCode() : 0;
    }

    /**
     * Controlla attivamente se le parole di bypass sono cambiate rispetto all'ultimo controllo.
     * Se sono cambiate, pulisce la cache all'istante (Bypass Security System).
     */
    private void checkBypassSecurity() {
        List<String> bypassWords = plugin.getConfig().getStringList("bypass_words");
        int currentHash = bypassWords != null ? bypassWords.hashCode() : 0;
        if (currentHash != this.lastBypassWordsHash) {
            this.translationCache.clear();
            this.lastBypassWordsHash = currentHash;
        }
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
            String translated = getOrTranslateSynchronous(player, meta.getDisplayName(), 40);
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
                String translated = getOrTranslateSynchronous(player, line, 25);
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
        String strippedTitle = cleanAllColors(title);
        String mainGuiTitle = cleanAllColors(plugin.getMessage("language.gui-title"));
        return strippedTitle.equals(mainGuiTitle) || strippedTitle.startsWith("Confirm:");
    }

    private void handleTitle(PacketContainer packet, Player player) {
        int index = (packet.getChatComponents().size() > 1) ? 1 : 0;

        WrappedChatComponent wcc = packet.getChatComponents().read(index);
        if (wcc == null) return;

        String rawText = extractRawText(wcc.getJson());
        if (rawText.isEmpty() || isVanillaTitle(rawText) || isInternalGui(rawText)) return;

        String translated = getOrTranslateSynchronous(player, rawText, 350);
        if (translated != null) {
            if (translated.startsWith("\"") && translated.endsWith("\"") && translated.length() > 1) {
                translated = translated.substring(1, translated.length() - 1);
            }

            if (!LEADING_SPACES_PATTERN.matcher(rawText).find()) {
                translated = centerTitleText(translated);
            }

            net.kyori.adventure.text.Component titleComp = getLegacySerializer().deserialize(translated);
            String safeJson = getGsonSerializer().serialize(titleComp);
            packet.getChatComponents().write(index, WrappedChatComponent.fromJson(safeJson));
        }
    }

    private String getOrTranslateSynchronous(Player player, String originalText, int timeoutMs) {
        if (originalText == null || originalText.isEmpty() || originalText.contains("§8§t")) return null;
        checkBypassSecurity();

        String textWithSectionSymbols = ChatColor.translateAlternateColorCodes('&', originalText);

        if (cleanAllColors(textWithSectionSymbols).trim().isEmpty()) {
            return textWithSectionSymbols;
        }

        String lang = plugin.getDatabaseManager().getPlayerLanguage(player.getUniqueId());

        String leadingSpaces = "";
        Matcher spaceMatcher = LEADING_SPACES_PATTERN.matcher(textWithSectionSymbols);
        if (spaceMatcher.find()) {
            leadingSpaces = spaceMatcher.group(1);
        }
        String textWithoutLeadingSpaces = textWithSectionSymbols.substring(leadingSpaces.length());

        boolean isSmallCaps = detectSmallCaps(textWithoutLeadingSpaces);
        String normalText = convertFromSmallCaps(textWithoutLeadingSpaces);
        List<String> bypassWords = plugin.getConfig().getStringList("bypass_words");
        List<String> extractedBypass = new ArrayList<>();
        if (bypassWords != null && !bypassWords.isEmpty()) {
            StringBuilder sbRegex = new StringBuilder("(?i)\\b(");
            for (int i = 0; i < bypassWords.size(); i++) {
                sbRegex.append(Pattern.quote(bypassWords.get(i))).append("[sSSub]?");
                if (i < bypassWords.size() - 1) sbRegex.append("|");
            }
            sbRegex.append(")\\b");

            Matcher bypassMatcher = Pattern.compile(sbRegex.toString()).matcher(normalText);
            StringBuffer sbBuffer = new StringBuffer();
            int bCount = 0;
            while (bypassMatcher.find()) {
                extractedBypass.add(bypassMatcher.group());
                bypassMatcher.appendReplacement(sbBuffer, "<span translate=\"no\">_BPS_" + bCount + "_</span>");
                bCount++;
            }
            bypassMatcher.appendTail(sbBuffer);
            normalText = sbBuffer.toString();
        }

        Matcher colorMatcher = VANILLA_COLOR_PATTERN.matcher(normalText);
        String secureColorText = colorMatcher.replaceAll("[#CLR_$1]");

        List<String> tokens = new ArrayList<>();
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(secureColorText);
        StringBuilder sb = new StringBuilder();
        int lastEnd = 0, count = 0;
        while (matcher.find()) {
            sb.append(secureColorText, lastEnd, matcher.start());
            tokens.add(matcher.group());
            sb.append("_TK_").append(count++).append("_");
            lastEnd = matcher.end();
        }
        sb.append(secureColorText.substring(lastEnd));
        String textToTranslate = sb.toString().trim();
        String checkEmpty = cleanAllColors(textToTranslate)
                .replaceAll("(?i)_TK_\\d+_", "")
                .replaceAll("(?i)<span[^>]*>_BPS_\\d+_<\\/span>", "")
                .trim();

        if (checkEmpty.isEmpty()) {
            return leadingSpaces + finalizeText(textToTranslate, tokens, extractedBypass, isSmallCaps);
        }

        String cacheKey = lang + ":" + textToTranslate + ":" + isSmallCaps;

        if (translationCache.containsKey(cacheKey)) {
            plugin.getAnalyticsManager().logMessage(player.getName(), lang, "GUI", true, true, 1);
            return leadingSpaces + finalizeText(translationCache.get(cacheKey), tokens, extractedBypass, isSmallCaps);
        }

        if (!pendingTranslations.contains(cacheKey)) {
            pendingTranslations.add(cacheKey);

            CompletableFuture<String> future = plugin.getTranslationEngine().translate("auto", lang, textToTranslate);

            future.thenAccept(translated -> {
                if (translated != null) {
                    translationCache.put(cacheKey, translated);
                    plugin.getAnalyticsManager().logMessage(player.getName(), lang, "GUI", true, false, 0);

                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        if (player.isOnline()) {
                            player.updateInventory();
                        }
                        pendingTranslations.remove(cacheKey);
                    });
                } else {
                    pendingTranslations.remove(cacheKey);
                }
            });

            try {
                String quickResult = future.get(timeoutMs, TimeUnit.MILLISECONDS);
                if (quickResult != null) {
                    return leadingSpaces + finalizeText(quickResult, tokens, extractedBypass, isSmallCaps);
                }
            } catch (TimeoutException e) {
                plugin.getAnalyticsManager().logError("MP-101", "Timeout Gui: " + timeoutMs + "ms");
            } catch (Exception e) {
                plugin.getAnalyticsManager().logError("MP-401", "Gui Error: " + e.getMessage());
            }
        }
        return null;
    }

    private String finalizeText(String translated, List<String> tokens, List<String> extractedBypass, boolean toSmallCaps) {
        String result = translated;
        for (int i = 0; i < tokens.size(); i++) {
            result = result.replaceAll("(?i)_TK_" + i + "_", Matcher.quoteReplacement(tokens.get(i)));
        }
        Matcher bpsMatcher = BPS_DECODE_PATTERN.matcher(result);
        StringBuffer sb = new StringBuffer();
        while (bpsMatcher.find()) {
            int index = Integer.parseInt(bpsMatcher.group(1));
            if (index < extractedBypass.size()) {
                bpsMatcher.appendReplacement(sb, Matcher.quoteReplacement(extractedBypass.get(index)));
            } else {
                bpsMatcher.appendReplacement(sb, "");
            }
        }
        bpsMatcher.appendTail(sb);
        result = sb.toString();
        for (int i = 0; i < extractedBypass.size(); i++) {
            result = result.replaceAll("(?i)_BPS_" + i + "_", Matcher.quoteReplacement(extractedBypass.get(i)));
        }
        result = result.replaceAll("\\[#CLR_([0-9a-fk-orx])\\]", "§$1");
        result = result.replaceAll("\\[#clr_([0-9a-fk-orx])\\]", "§$1");

        if (toSmallCaps) {
            result = convertToSmallCaps(result);
        }

        if (result.startsWith("\"") && result.endsWith("\"") && result.length() > 1) {
            result = result.substring(1, result.length() - 1);
        }

        return result.trim() + "§8§t";
    }

    private String centerTitleText(String text) {
        if (text == null || text.isEmpty()) return text;

        String clean = cleanAllColors(text);
        int textLength = clean.length();
        int targetWidth = 32;

        if (textLength >= targetWidth) return text;

        int spacesNeeded = (targetWidth - textLength) / 2;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < spacesNeeded; i++) {
            sb.append(" ");
        }

        return sb.toString() + text;
    }

    private String cleanAllColors(String text) {
        if (text == null) return "";
        return STRIP_ALL_COLORS_PATTERN.matcher(text).replaceAll("");
    }

    private boolean detectSmallCaps(String text) {
        int smallCapsCount = 0;
        for (char c : text.toCharArray()) {
            if (TO_NORMAL.containsKey(c)) smallCapsCount++;
        }
        return smallCapsCount > 2;
    }

    private String convertFromSmallCaps(String text) {
        StringBuilder sb = new StringBuilder();
        for (char c : text.toCharArray()) {
            sb.append(TO_NORMAL.getOrDefault(c, c));
        }
        return sb.toString();
    }

    private String convertToSmallCaps(String text) {
        StringBuilder sb = new StringBuilder();
        boolean isColor = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '§') {
                isColor = true;
                sb.append(c);
                continue;
            }
            if (isColor) {
                isColor = false;
                sb.append(c);
                continue;
            }
            sb.append(TO_SMALL_CAPS.getOrDefault(c, c));
        }
        return sb.toString();
    }

    private String extractRawText(String json) {
        if (json == null) return "";
        if (json.startsWith("\"") && json.endsWith("\"") && json.length() > 1) {
            json = json.substring(1, json.length() - 1).replace("\\\"", "\"");
        }
        if (json.startsWith("{")) {
            try {
                return getLegacySerializer().serialize(getGsonSerializer().deserialize(json));
            } catch (Exception e) { return json; }
        }
        return json;
    }

    private boolean isVanillaTitle(String text) {
        if (text == null || text.isEmpty()) return true;
        String t = cleanAllColors(text).toLowerCase().trim();
        return t.matches(".*(chest|container|anvil|inventory|barrel|hopper|furnace|crafting|crafter|shulker|enchant|loom|smoker|upgrade|cartography|stonecutter|beacon|lectern|brewing|dispenser|dropper).*") ||
                t.matches(".*(baule|cassa|incudine|inventario|barile|tramoggia|fornace|creazione|crafter).*") ||
                t.equals("repair & name") || t.equals("repair & disenchant");
    }

    private static LegacyComponentSerializer getLegacySerializer() { return LegacyComponentSerializer.legacySection(); }
    private static GsonComponentSerializer getGsonSerializer() { return GsonComponentSerializer.gson(); }
}