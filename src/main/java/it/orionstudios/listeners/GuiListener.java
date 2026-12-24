package it.orionstudios.listeners;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerOpenWindow;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import it.orionstudios.MultiPlanet;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import it.orionstudios.translations.cache.TranslationCache;
import java.util.concurrent.CompletableFuture;

public class GuiListener implements Listener {
    private final MultiPlanet plugin;
    private final TranslationCache cacheV2;
    private static final String CACHE_REVISION = "gui-bypass-first-v2";
    private final Map<TranslationCache.Key, CompletableFuture<String>> pendingV2 = new ConcurrentHashMap<>();

    private volatile boolean itemPacketConversionWarningLogged = false;

    private void warnItemPacketConversion(RuntimeException exception) {
        if (itemPacketConversionWarningLogged) return;
        synchronized (this) {
            if (itemPacketConversionWarningLogged) return;
            itemPacketConversionWarningLogged = true;
        }
        plugin.getLogger().warning(
                "[GUI] Impossibile convertire gli ItemStack dei pacchetti tramite ProtocolLib. " +
                "La traduzione degli item GUI viene saltata per questi pacchetti. " +
                "Aggiorna ProtocolLib a una build compatibile con questa versione di Purpur. " +
                "Dettaglio: " + exception.getClass().getSimpleName() + ": " + exception.getMessage()
        );
    }

    private static final int MAX_L1_CACHE_ENTRIES = 10_000;
    private final Map<String, String> translationCache = Collections.synchronizedMap(
            new LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MAX_L1_CACHE_ENTRIES;
                }
            });


    private int lastBypassWordsHash = 0;
    private static final char BPS = '\u2302';
    private static final Pattern BPS_PAT = Pattern.compile("\u2302(\\d+)\u2302");
    private static final char TK = '\u25CA';
    private static final Pattern TK_PAT = Pattern.compile("\u25CA(\\d+)\u25CA");

    private static final char CT = '\u2726';
    private static final Pattern CT_PAT = Pattern.compile("\u2726(\\d+)\u2726");
    
    private final Map<String, Map<String, String>> customTranslationIndex = new ConcurrentHashMap<>();
    private static final Pattern SEG_TAG_PAT = Pattern.compile("\\[C(\\d+)\\](.*?)\\[/C\\1\\]", Pattern.DOTALL);
    private static final Pattern STRIP_ALL   = Pattern.compile("(?i)§[0-9a-fk-orx]|§x(§[0-9a-f]){6}");
    private static final Pattern LEAD_SPACE  = Pattern.compile("^([\\s\u00A0]+)");
    private static final Pattern PREFIX_SYM  = Pattern.compile("^([^a-zA-Z0-9_\\s%\u2302\u25CA]+[\\s\u00A0]*)");
    private static final Pattern PLACEHOLDER = Pattern.compile("(?i)%((?!multiplanet_translate_)[^%]+)%|&#[a-fA-F0-9]{6}");

    private static final Pattern MINIMESSAGE_TAG_FALLBACK = Pattern.compile("</?[a-zA-Z_][a-zA-Z0-9_]*(:[^<>]*)?>");

    private static final char PERCENT_MASK = '\uE000';
    private static final Pattern MP_WRAP_PAT = Pattern.compile("(?i)%multiplanet_translate_(.*?)%");

    private volatile Pattern bypassPattern;
    private volatile int bypassPatternHash = Integer.MIN_VALUE;
    private volatile Pattern customTranslationPattern;

    private static final Set<String> VANILLA_ATTRIBUTE_KEYWORDS = Set.of(
            "attack damage", "attack speed", "armor toughness",
            "knockback resistance", "movement speed", "max health",
            "luck", "reach distance", "mining speed"
    );
    private static final Set<Material> EXCLUDED_FOODS = EnumSet.of(
            Material.BEEF, Material.COOKED_BEEF,
            Material.CHICKEN, Material.COOKED_CHICKEN,
            Material.PORKCHOP, Material.COOKED_PORKCHOP,
            Material.MUTTON, Material.COOKED_MUTTON,
            Material.RABBIT, Material.COOKED_RABBIT,
            Material.COD, Material.COOKED_COD,
            Material.SALMON, Material.COOKED_SALMON,
            Material.POISONOUS_POTATO, Material.BAKED_POTATO, Material.POTATO,
            Material.CARROT, Material.GOLDEN_CARROT,
            Material.APPLE, Material.GOLDEN_APPLE, Material.ENCHANTED_GOLDEN_APPLE,
            Material.BREAD, Material.COOKIE, Material.CAKE,
            Material.PUMPKIN_PIE, Material.SWEET_BERRIES, Material.GLOW_BERRIES,
            Material.MELON_SLICE, Material.HONEY_BOTTLE, Material.SUSPICIOUS_STEW,
            Material.MUSHROOM_STEW, Material.RABBIT_STEW, Material.BEETROOT_SOUP
    );
    private static final String NA = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final String SA = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";
    private static final Map<Character, Character> TO_NORMAL    = new HashMap<>();
    private static final Map<Character, Character> TO_SMALLCAPS = new HashMap<>();
    static {
        int len = Math.min(NA.length(), SA.length());
        for (int i = 0; i < len; i++) {
            char n = NA.charAt(i);
            char s = SA.charAt(i);
            TO_NORMAL.put(s, Character.toLowerCase(n));
            TO_SMALLCAPS.put(Character.toLowerCase(n), s);
            TO_SMALLCAPS.put(Character.toUpperCase(n), s);
        }
        TO_NORMAL.put('ɪ', 'i'); TO_NORMAL.put('ꜰ', 'f'); TO_NORMAL.put('ᴏ', 'o');
        TO_NORMAL.put('ꜱ', 's'); TO_NORMAL.put('x', 'x'); TO_NORMAL.put('ᴇ', 'e');
        TO_NORMAL.put('ᴘ', 'p'); TO_NORMAL.put('ʀ', 'r'); TO_NORMAL.put('ᴄ', 'c');
        TO_NORMAL.put('ᴍ', 'm'); TO_NORMAL.put('ɴ', 'n'); TO_NORMAL.put('ʟ', 'l');
        TO_NORMAL.put('ᴜ', 'u'); TO_NORMAL.put('ᴅ', 'd'); TO_NORMAL.put('ʙ', 'b');
        TO_NORMAL.put('ɢ', 'g'); TO_NORMAL.put('ʜ', 'h'); TO_NORMAL.put('ᴊ', 'j');
        TO_NORMAL.put('ᴋ', 'k'); TO_NORMAL.put('ǫ', 'q'); TO_NORMAL.put('ᴛ', 't');
        TO_NORMAL.put('ᴠ', 'v'); TO_NORMAL.put('ᴡ', 'w'); TO_NORMAL.put('ʏ', 'y');
        TO_NORMAL.put('ᴢ', 'z'); TO_NORMAL.put('ᴀ', 'a');
    }

    private record ColoredSegment(String colorCode, String plainText, boolean isHex) {}

    private record TransUnit(String plainText, List<String> colors, boolean isGradient) {}

    private static class Counter { int items, lores, titles; }

    public GuiListener(MultiPlanet plugin) {
        this.plugin = plugin;
        this.cacheV2 = plugin.getCache();
        updateBypassHash();
        reloadCustomTranslations();
        registerListeners();
    }

    public void clearCache() {
        translationCache.clear();
        pendingV2.clear();
        updateBypassHash();
        reloadCustomTranslations();
    }

    private void reloadCustomTranslations() {
        customTranslationIndex.clear();
        org.bukkit.configuration.ConfigurationSection section = plugin.getConfig().getConfigurationSection("custom-translation");
        if (section == null) {
            customTranslationPattern = null;
            return;
        }

        for (String entryKey : section.getKeys(false)) {
            org.bukkit.configuration.ConfigurationSection entry = section.getConfigurationSection(entryKey);
            if (entry == null) continue;

            Map<String, String> langMap = new LinkedHashMap<>();
            for (String langCode : entry.getKeys(false)) {
                String value = entry.getString(langCode);
                if (value != null && !value.isBlank()) {
                    langMap.put(langCode.toLowerCase(), value);
                }
            }
            if (langMap.isEmpty()) continue;

            for (String triggerValue : langMap.values()) {
                customTranslationIndex.put(triggerValue.toLowerCase(), langMap);
            }
        }

        if (customTranslationIndex.isEmpty()) {
            customTranslationPattern = null;
            return;
        }
        List<String> triggers = new ArrayList<>(customTranslationIndex.keySet());
        triggers.sort((a, b) -> b.length() - a.length());
        StringBuilder rx = new StringBuilder("(?iu)\\b(");
        for (int i = 0; i < triggers.size(); i++) {
            rx.append(Pattern.quote(triggers.get(i)));
            if (i < triggers.size() - 1) rx.append("|");
        }
        rx.append(")\\b");
        customTranslationPattern = Pattern.compile(rx.toString());
    }

    private String maskCustomTranslations(String markedText, String targetLang, List<String> replacementsOut) {
        Pattern pat = customTranslationPattern;
        if (markedText == null || markedText.isBlank() || pat == null) return markedText;

        Matcher m = pat.matcher(markedText);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String matched = m.group().toLowerCase();
            Map<String, String> langMap = customTranslationIndex.get(matched);
            String replacement = (langMap != null) ? langMap.get(targetLang.toLowerCase()) : null;
            if (replacement == null) {

                continue;
            }
            int idx = replacementsOut.size();
            replacementsOut.add(replacement);
            m.appendReplacement(sb, Matcher.quoteReplacement(CT + String.valueOf(idx) + CT));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private Pattern getBypassPattern(List<String> bypassWords) {
        int h = bypassWords.hashCode();
        Pattern p = bypassPattern;
        if (p != null && bypassPatternHash == h) return p;
        synchronized (this) {
            if (bypassPattern == null || bypassPatternHash != h) {
                StringBuilder rx = new StringBuilder("(?i)\\b(");
                for (int i = 0; i < bypassWords.size(); i++) {
                    rx.append(Pattern.quote(bypassWords.get(i))).append("(?:es|s)?");
                    if (i < bypassWords.size() - 1) rx.append("|");
                }
                rx.append(")\\b");
                bypassPattern = Pattern.compile(rx.toString());
                bypassPatternHash = h;
            }
            return bypassPattern;
        }
    }

    private String unwrapMultiplanetPlaceholder(String text) {
        if (text == null || text.indexOf("multiplanet_translate_") < 0) return text;
        Matcher m = MP_WRAP_PAT.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String inner = m.group(1).replace(PERCENT_MASK, '%');
            m.appendReplacement(sb, Matcher.quoteReplacement(inner));
        }
        m.appendTail(sb);
        return sb.toString();
    }


    private PacketListenerAbstract packetListener;

    private void registerListeners() {
        packetListener = new PacketListenerAbstract(PacketListenerPriority.HIGHEST) {
            @Override
            public void onPacketSend(PacketSendEvent event) {
                if (!(event.getPlayer() instanceof Player player) || !player.isOnline()) return;

                try {
                    if (event.getPacketType() == PacketType.Play.Server.OPEN_WINDOW) {
                        if (!plugin.getConfig().getBoolean("translation.guis.guis", true)) return;

                        WrapperPlayServerOpenWindow packet = new WrapperPlayServerOpenWindow(event);
                        handleTitle(packet, player, new Counter());
                        event.markForReEncode(true);
                        return;
                    }

                    if (event.getPacketType() == PacketType.Play.Server.SET_SLOT) {
                        WrapperPlayServerSetSlot packet = new WrapperPlayServerSetSlot(event);
                        int windowId = packet.getWindowId();
                        int slot = packet.getSlot();

                        if (!shouldTranslateSlot(windowId, slot)) return;

                        ItemStack item = SpigotConversionUtil.toBukkitItemStack(packet.getItem());
                        if (processItem(player, item, new Counter())) {
                            packet.setItem(SpigotConversionUtil.fromBukkitItemStack(item));
                            event.markForReEncode(true);
                        }
                        return;
                    }

                    if (event.getPacketType() == PacketType.Play.Server.WINDOW_ITEMS) {
                        WrapperPlayServerWindowItems packet = new WrapperPlayServerWindowItems(event);
                        int windowId = packet.getWindowId();

                        List<com.github.retrooper.packetevents.protocol.item.ItemStack> packetItems =
                                packet.getItems();

                        if (packetItems == null || packetItems.isEmpty()) return;

                        List<com.github.retrooper.packetevents.protocol.item.ItemStack> updatedItems =
                                new ArrayList<>(packetItems);

                        boolean changed = false;
                        Counter counter = new Counter();

                        for (int slot = 0; slot < updatedItems.size(); slot++) {
                            if (!shouldTranslateSlot(windowId, slot)) continue;

                            com.github.retrooper.packetevents.protocol.item.ItemStack packetItem =
                                    updatedItems.get(slot);

                            if (packetItem == null || packetItem.isEmpty()) continue;

                            ItemStack item = SpigotConversionUtil.toBukkitItemStack(packetItem);

                            if (processItem(player, item, counter)) {
                                updatedItems.set(slot, SpigotConversionUtil.fromBukkitItemStack(item));
                                changed = true;
                            }
                        }

                        if (changed) {
                            packet.setItems(updatedItems);
                            event.markForReEncode(true);
                        }
                    }
                } catch (RuntimeException exception) {
                    warnItemPacketConversion(exception);
                } catch (Exception exception) {
                    plugin.logDebug("[GUI] Error PacketEvents: " + exception.getMessage(), "ERROR");
                }
            }
        };

        PacketEvents.getAPI().getEventManager().registerListener(packetListener);
    }


    private boolean processItem(Player player, ItemStack item, Counter cnt) {
        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) return false;

        ItemMeta meta     = item.getItemMeta();
        boolean  modified = false;

        if (meta.hasDisplayName()) {
            String orig = meta.getDisplayName();
            if (!isVanillaDisplayName(item, orig)) {
                String tr = getOrTranslate(player, orig, false, "ITEM_NAME", item.getType().name());
                if (tr != null && !cleanColors(tr).equalsIgnoreCase(cleanColors(orig))) {
                    meta.setDisplayName(tr);
                    modified = true;
                    cnt.items++;
                }
            }
        }

        if (meta.hasLore()) {
            List<String> lore    = meta.getLore();
            List<String> newLore = new ArrayList<>(lore.size());
            boolean      changed = false;

            for (String line : lore) {
                if (isVanillaLoreLine(line)) {
                    newLore.add(line);
                    continue;
                }
                String tr = getOrTranslate(player, line, true, "ITEM_LORE", item.getType().name());
                if (tr != null) {
                    newLore.add(tr);
                    if (!cleanColors(tr).equalsIgnoreCase(cleanColors(line))) {
                        changed = true;
                        cnt.lores++;
                    }
                } else {
                    newLore.add(line);
                }
            }
            if (changed) {
                meta.setLore(newLore);
                modified = true;
            }
        }
        if (modified) item.setItemMeta(meta);
        return modified;
    }


    private void handleTitle(WrapperPlayServerOpenWindow packet, Player player, Counter cnt) {
        net.kyori.adventure.text.Component title = packet.getTitle();
        if (title == null) return;

        String raw = legacySerializer().serialize(title);

        if (raw.isEmpty() || isVanillaTitle(raw) || isInternalGui(raw)) return;

        String translated = getOrTranslate(player, raw, false, "GUI_TITLE", "window-type");
        if (translated == null || translated.equals(raw)) return;

        cnt.titles++;

        if (translated.startsWith("\"") && translated.endsWith("\"") && translated.length() > 1) {
            translated = translated.substring(1, translated.length() - 1);
        }

        if (!LEAD_SPACE.matcher(raw).find()) {
            translated = centerTitle(translated);
        }

        packet.setTitle(legacySerializer().deserialize(translated));
    }


    private String getOrTranslate(Player player, String original, boolean isLore, String context, String identity) {
        if (original == null || original.isEmpty()) return original;
        if (original.endsWith("§8§t")) original = original.substring(0, original.length() - 4);
        checkBypassSecurity();
        String normalized = normalize(original);

        normalized = unwrapMultiplanetPlaceholder(normalized);
        if (cleanColors(normalized).trim().isEmpty()) return normalized;

        String lang = plugin.getDatabaseManager().getPlayerLanguageCached(player.getUniqueId());
        if (lang == null || lang.isBlank()) return normalized;

        Matcher sm      = LEAD_SPACE.matcher(normalized);
        String  leading = sm.find() ? sm.group(1) : "";
        String  text    = normalized.substring(leading.length());

        boolean isSmallCaps = detectSmallCaps(text);
        if (isSmallCaps) text = fromSmallCaps(text);

        String cleanText = cleanColors(text);
        boolean isOriginalAllCaps = cleanText.equals(cleanText.toUpperCase()) && !cleanText.equals(cleanText.toLowerCase());

        List<ColoredSegment> segments = extractColoredSegments(text);

        List<TransUnit> units = buildUnits(segments);

        String firstPlain     = units.isEmpty() ? "" : units.get(0).plainText();
        Matcher symM          = PREFIX_SYM.matcher(firstPlain);
        String  prefixSymbols = symM.find() ? symM.group(1) : "";
        String  prefixColor   = (!units.isEmpty() && !units.get(0).colors().isEmpty())
                ? units.get(0).colors().get(0) : "";

        List<String>          bypassed      = new ArrayList<>();
        StringBuilder         markedBuilder = new StringBuilder();
        List<TransUnit>       tagUnits      = new ArrayList<>();
        int tagIndex = 0;

        for (int i = 0; i < units.size(); i++) {
            TransUnit u     = units.get(i);
            String    plain = u.plainText();
            TransUnit adjusted = u;

            if (i == 0 && !prefixSymbols.isEmpty()) {
                plain = plain.substring(Math.min(prefixSymbols.length(), plain.length()));
                if (u.isGradient()) {
                    int cut = Math.min(prefixSymbols.length(), u.colors().size());
                    adjusted = new TransUnit(plain, u.colors().subList(cut, u.colors().size()), true);
                } else {
                    adjusted = new TransUnit(plain, u.colors(), false);
                }
            }
            if (plain.isEmpty()) continue;

            tagUnits.add(adjusted);
            markedBuilder.append("[C").append(tagIndex).append("]")
                    .append(plain)
                    .append("[/C").append(tagIndex).append("]");
            tagIndex++;
        }
        String markedText = markedBuilder.toString();

        List<String> customTranslated = new ArrayList<>();
        List<String> bypassWords = plugin.getConfig().getStringList("bypass_words");
        if (bypassWords != null && !bypassWords.isEmpty()) {
            
            Pattern       bp  = getBypassPattern(bypassWords);
            Matcher       bm  = bp.matcher(markedText);
            StringBuffer  buf = new StringBuffer();
            while (bm.find()) {
                int bi = bypassed.size(); bypassed.add(bm.group());
                bm.appendReplacement(buf, BPS + String.valueOf(bi) + BPS);
            }
            bm.appendTail(buf);
            markedText = buf.toString();
        }
        markedText = maskCustomTranslations(markedText, lang, customTranslated);
        List<String> tokens = new ArrayList<>();
        {
            Matcher      pm    = PLACEHOLDER.matcher(markedText);
            StringBuffer buf   = new StringBuffer();
            int          count = 0;
            while (pm.find()) {
                tokens.add(pm.group());
                pm.appendReplacement(buf, TK + String.valueOf(count++) + TK);
            }
            pm.appendTail(buf);
            markedText = buf.toString().trim();
        }
        String checkEmpty = markedText
                .replaceAll("\\[/?C\\d+\\]", "")
                .replaceAll(TK + "\\d+" + TK, "")
                .replaceAll(BPS + "\\d+" + BPS, "")
                .replaceAll(Pattern.quote(String.valueOf(CT)) + "\\d+" + Pattern.quote(String.valueOf(CT)), "")
                .trim();
        final String          finalMarked    = markedText;
        final List<TransUnit> finalTagUnits  = tagUnits;
        final String          finalLeading   = leading;
        final String          finalPrefixSym = prefixSymbols;
        final String          finalPrefixCol = prefixColor;
        final boolean         finalSC        = isSmallCaps;
        final boolean         finalAC        = isOriginalAllCaps;
        final List<String>    finalTok       = tokens;
        final List<String>    finalByp       = bypassed;
        final List<String>    finalCustom    = customTranslated;
        if (checkEmpty.isEmpty()) {
            return finalLeading + rebuild(finalTagUnits, finalMarked, finalTok, finalByp, finalCustom, finalPrefixSym, finalPrefixCol, finalSC, finalAC);
        }

        TranslationCache.Key key = new TranslationCache.Key(
                TranslationCache.Area.GUI,
                lang.toLowerCase(Locale.ROOT),
                context,
                identity,
                finalMarked,
                CACHE_REVISION
        );

        String translated = cacheV2.getIfPresent(key);
        if (translated != null && !translated.isBlank()) {
            return finalLeading + rebuild(finalTagUnits, translated, finalTok, finalByp, finalCustom,
                    finalPrefixSym, finalPrefixCol, finalSC, finalAC);
        }

        pendingV2.computeIfAbsent(key, ignored -> {
            CompletableFuture<String> future = new CompletableFuture<>();
            cacheV2.lookup(key).whenComplete((stored, readError) -> {
                if (stored != null && !stored.isBlank()) {
                    future.complete(stored);
                    return;
                }
                if (readError != null) {
                    plugin.logDebug("[GUI] Reading cache: " + readError.getMessage(), "DEBUG");
                }
                try {
                    plugin.getTranslationEngine().translate("auto", lang, finalMarked)
                            .whenComplete((value, error) -> {
                                if (error != null) {
                                    future.completeExceptionally(error);
                                    return;
                                }
                                if (value == null || value.isBlank() || !validMarkedResult(value, finalTagUnits.size())) {
                                    future.complete(finalMarked);
                                    return;
                                }
                                cacheV2.save(key, value).whenComplete((unused, saveError) -> {
                                    if (saveError != null) {
                                        future.completeExceptionally(saveError);
                                    } else {
                                        future.complete(value);
                                    }
                                });
                            });
                } catch (Exception exception) {
                    future.completeExceptionally(exception);
                }
            });
            future.whenComplete((value, error) -> {
                pendingV2.remove(key, future);
                if (error != null) {
                    plugin.logDebug("[GUI] Translated: " + error.getMessage(), "DEBUG");
                } else if (value != null && !value.equals(finalMarked) && !"GUI_TITLE".equals(context)) {
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        if (player.isOnline()) player.updateInventory();
                    });
                }
            });
            return future;
        });
        return normalized;
    }

    private boolean validMarkedResult(String text, int count) {
        if (count == 0) return false;
        for (int i = 0; i < count; i++) {
            if (!text.contains("[C" + i + "]") || !text.contains("[/C" + i + "]")) return false;
        }
        return true;
    }

    private List<TransUnit> buildUnits(List<ColoredSegment> segments) {
        List<TransUnit> units = new ArrayList<>();
        int i = 0;
        while (i < segments.size()) {
            ColoredSegment seg = segments.get(i);
            if (seg.isHex()) {
                StringBuilder text   = new StringBuilder();
                List<String>  colors = new ArrayList<>();
                int j = i;
                while (j < segments.size() && segments.get(j).isHex()) {
                    ColoredSegment s = segments.get(j);
                    for (int k = 0; k < s.plainText().length(); k++) colors.add(s.colorCode());
                    text.append(s.plainText());
                    j++;
                }
                units.add(new TransUnit(text.toString(), colors, true));
                i = j;
            } else {
                units.add(new TransUnit(seg.plainText(), List.of(seg.colorCode()), false));
                i++;
            }
        }
        return units;
    }

    private List<ColoredSegment> extractColoredSegments(String text) {
        List<ColoredSegment> result = new ArrayList<>();
        if (text == null || text.isEmpty()) return result;
        String        currentColor   = "";
        String        currentFormats = "";
        boolean       currentIsHex   = false;
        StringBuilder currentPlain  = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '§' && i + 1 < text.length()) {
                char code = Character.toLowerCase(text.charAt(i + 1));
                if (code == 'x' && i + 13 < text.length()) {
                    String candidate = text.substring(i, i + 14);
                    if (candidate.matches("§x(§[0-9a-fA-F]){6}")) {
                        if (currentPlain.length() > 0) {
                            result.add(new ColoredSegment(currentColor + currentFormats, currentPlain.toString(), currentIsHex));
                            currentPlain = new StringBuilder();
                        }
                        currentColor   = candidate;
                        currentFormats = "";
                        currentIsHex   = true;
                        i += 14;
                        continue;
                    }

                    plugin.logDebug("extractColoredSegments(): malformed §x hex sequence near index " + i + " in '" + text + "'", "DEBUG");
                }
                if (code == 'r') {
                    if (currentPlain.length() > 0) {
                        result.add(new ColoredSegment(currentColor + currentFormats, currentPlain.toString(), currentIsHex));
                        currentPlain = new StringBuilder();
                    }
                    currentColor   = "";
                    currentFormats = "";
                    currentIsHex   = false;
                    i += 2;
                    continue;
                }
                if ("0123456789abcdef".indexOf(code) >= 0) {
                    if (currentPlain.length() > 0) {
                        result.add(new ColoredSegment(currentColor + currentFormats, currentPlain.toString(), currentIsHex));
                        currentPlain = new StringBuilder();
                    }
                    currentColor   = "§" + code;
                    currentFormats = "";
                    currentIsHex   = false;
                    i += 2;
                    continue;
                }
                if ("klmno".indexOf(code) >= 0) {
                    if (currentPlain.length() > 0) {
                        result.add(new ColoredSegment(currentColor + currentFormats, currentPlain.toString(), currentIsHex));
                        currentPlain = new StringBuilder();
                    }
                    String fmt = "§" + code;
                    if (!currentFormats.contains(fmt)) currentFormats += fmt;
                    i += 2;
                    continue;
                }
                i += 2;
                continue;
            }
            currentPlain.append(c);
            i++;
        }
        if (currentPlain.length() > 0)
            result.add(new ColoredSegment(currentColor + currentFormats, currentPlain.toString(), currentIsHex));
        if (result.isEmpty())
            result.add(new ColoredSegment("", text, false));
        return result;
    }

    private String rebuild(
            List<TransUnit> tagUnits,
            String          translatedMarked,
            List<String>    tokens,
            List<String>    bypassed,
            List<String>    customTranslated,
            String          prefixSymbols,
            String          prefixColor,
            boolean         toSmallCaps,
            boolean         toAllCaps
    ) {
        for (int i = 0; i < tokens.size(); i++)
            translatedMarked = translatedMarked.replace(TK + String.valueOf(i) + TK, tokens.get(i));

        Matcher      bm  = BPS_PAT.matcher(translatedMarked);
        StringBuffer bsb = new StringBuffer();
        while (bm.find()) {
            int bi = Integer.parseInt(bm.group(1));
            bm.appendReplacement(bsb, Matcher.quoteReplacement(bi < bypassed.size() ? bypassed.get(bi) : ""));
        }
        bm.appendTail(bsb);
        translatedMarked = bsb.toString();

        Matcher      cm  = CT_PAT.matcher(translatedMarked);
        StringBuffer csb = new StringBuffer();
        while (cm.find()) {
            int ci = Integer.parseInt(cm.group(1));
            cm.appendReplacement(csb, Matcher.quoteReplacement(ci < customTranslated.size() ? customTranslated.get(ci) : ""));
        }
        cm.appendTail(csb);
        translatedMarked = csb.toString();

        Matcher tagM = SEG_TAG_PAT.matcher(translatedMarked);

        if (!tagM.find()) {
            String plain = translatedMarked.replaceAll("\\[/?C\\d+\\]", "");
            plain = cleanColors(plain);
            String        fallbackColor = (!tagUnits.isEmpty() && !tagUnits.get(0).colors().isEmpty())
                    ? tagUnits.get(0).colors().get(0) : "";
            StringBuilder out           = new StringBuilder();
            if (!prefixSymbols.isEmpty()) out.append(prefixColor).append(toAllCaps ? prefixSymbols.toUpperCase() : prefixSymbols);
            if (!fallbackColor.isEmpty()) out.append(fallbackColor);

            if (toAllCaps) plain = plain.toUpperCase();
            out.append(toSmallCaps ? toSmallCaps(plain) : plain);
            return out.toString();
        }

        tagM.reset();
        StringBuilder out = new StringBuilder();
        if (!prefixSymbols.isEmpty())
            out.append(prefixColor).append(toAllCaps ? prefixSymbols.toUpperCase() : prefixSymbols);

        while (tagM.find()) {
            int    tagIdx = Integer.parseInt(tagM.group(1));
            String segTr  = tagM.group(2);

            if (toAllCaps) segTr = segTr.toUpperCase();
            if (toSmallCaps) segTr = toSmallCaps(segTr);

            TransUnit u = (tagIdx >= 0 && tagIdx < tagUnits.size()) ? tagUnits.get(tagIdx) : null;
            if (u == null) {
                out.append(segTr);
                continue;
            }

            if (u.isGradient() && !segTr.isEmpty() && !u.colors().isEmpty()) {

                List<String> colors = u.colors();
                int oldLen = colors.size();
                int newLen = segTr.length();
                for (int c = 0; c < newLen; c++) {
                    int srcIdx = (oldLen <= 1 || newLen <= 1)
                            ? 0
                            : (int) Math.round(c * (oldLen - 1.0) / (newLen - 1.0));
                    srcIdx = Math.max(0, Math.min(srcIdx, oldLen - 1));
                    out.append(colors.get(srcIdx)).append(segTr.charAt(c));
                }
            } else {
                String color = u.colors().isEmpty() ? "" : u.colors().get(0);
                if (!color.isEmpty()) out.append(color);
                out.append(segTr);
            }
        }
        return out.toString();
    }

    private String normalize(String text) {
        if (text.startsWith("{") && text.contains("\"text\"")) {
            try {
                return legacySerializer().serialize(gsonSerializer().deserialize(text));
            } catch (Exception e) {
                plugin.logDebug("normalize(): JSON component parse failed on '" + text + "': " + e.getMessage(), "DEBUG");
            }
        }
        if (text.contains("<") && text.contains(">")) {
            try {
                return legacySerializer().serialize(MiniMessage.miniMessage().deserialize(text));
            } catch (Exception e) {

                plugin.logDebug("normalize(): MiniMessage parse failed on '" + text + "': " + e.getMessage() + " - stripping tags as fallback", "DEBUG");
                String stripped = MINIMESSAGE_TAG_FALLBACK.matcher(text).replaceAll("");
                return ChatColor.translateAlternateColorCodes('&', stripped);
            }
        }
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    private String cleanColors(String text) {
        if (text == null) return "";
        return STRIP_ALL.matcher(text).replaceAll("");
    }

    private boolean detectSmallCaps(String text) {
        String plain = cleanColors(text);
        if (plain.isEmpty()) return false;
        for (char ch : plain.toCharArray()) {
            if (TO_NORMAL.containsKey(ch) && ch != 'x') return true;
        }
        return false;
    }

    private String fromSmallCaps(String text) {
        StringBuilder sb = new StringBuilder();
        for (char c : text.toCharArray()) sb.append(TO_NORMAL.getOrDefault(c, c));
        return sb.toString();
    }

    private String toSmallCaps(String text) {
        StringBuilder sb   = new StringBuilder();
        boolean       skip = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '§') { skip = true; sb.append(c); continue; }
            if (skip)     { skip = false; sb.append(c); continue; }
            sb.append(TO_SMALLCAPS.getOrDefault(c, c));
        }
        return sb.toString();
    }

    private String centerTitle(String text) {
        if (text == null || text.isEmpty()) return text;
        if (!plugin.getConfig().getBoolean("guis-center-title", true)) {
            return text;
        }
        int len = cleanColors(text).length();
        if (len >= 32) return text;
        return " ".repeat((32 - len) / 2) + text;
    }

    private void updateBypassHash() {
        List<String> words = plugin.getConfig().getStringList("bypass_words");
        this.lastBypassWordsHash = words != null ? words.hashCode() : 0;
    }

    private void checkBypassSecurity() {
        List<String> words = plugin.getConfig().getStringList("bypass_words");
        int h = words != null ? words.hashCode() : 0;
        if (h != lastBypassWordsHash) { translationCache.clear(); lastBypassWordsHash = h; }
    }

    private boolean isInternalGui(String title) {
        if (title == null) return false;
        String s    = cleanColors(title);
        String main = cleanColors(plugin.getMessage("language.gui-title"));
        return s.equals(main) || s.startsWith("Confirm:");
    }

    private boolean isVanillaTitle(String text) {
        if (text == null || text.isEmpty()) return true;
        String t = cleanColors(text).toLowerCase().trim();
        if (text.contains("§") && t.length() > 15) return false;

        return t.equals("chest") || t.equals("container") || t.equals("anvil") || t.equals("inventory")
                || t.equals("barrel") || t.equals("hopper") || t.equals("furnace") || t.equals("crafting")
                || t.equals("baule") || t.equals("cassa") || t.equals("incudine") || t.equals("inventario")
                || t.equals("repair & name") || t.equals("repair & disenchant");
    }

    private boolean isVanillaDisplayName(ItemStack item, String displayName) {
        if (item == null || displayName == null || displayName.isEmpty()) return true;
        String plainDisplayName = cleanColors(displayName).trim().toLowerCase();
        Material mat = item.getType();
        String materialName = mat.name().replace("_", " ").toLowerCase();
        if (it.orionstudios.utils.VanillaItems.isIgnored(mat)) {
            if (plainDisplayName.equals(materialName)) return true;
            if (EXCLUDED_FOODS.contains(mat)) {
                if (mat == Material.COOKED_BEEF && plainDisplayName.equals("steak")) return true;
                if (mat == Material.COOKED_CHICKEN && plainDisplayName.equals("roast chicken")) return true;
                if (mat == Material.COOKED_PORKCHOP && plainDisplayName.equals("grilled porkchop")) return true;
                if (mat == Material.ENCHANTED_GOLDEN_APPLE && plainDisplayName.equals("notch apple")) return true;
                if (materialName.contains(plainDisplayName) || plainDisplayName.contains(materialName)) {
                    return true;
                }
            }
            if (!displayName.contains("§") || displayName.startsWith("item.") || displayName.startsWith("block.")) {
                return true;
            }
        }

        return false;
    }

    private boolean isVanillaLoreLine(String line) {
        if (line == null || line.isEmpty()) return false;
        String p = cleanColors(line).trim().toLowerCase();
        if (p.isEmpty()) return false;
        if (p.matches(".*when in (main|off) hand.*")) return true;
        if (p.matches("\\(while on (head|body|feet|legs)\\)")) return true;
        if (p.startsWith("repair cost")) return true;

        if (p.matches("[+\\-][\\d.]+ .+")) {
            String lower = p.toLowerCase();
            return VANILLA_ATTRIBUTE_KEYWORDS.stream().anyMatch(lower::contains);
        }
        return false;
    }

    private boolean shouldTranslateSlot(int windowId, int slot) {
        boolean guis = plugin.getConfig().getBoolean("translation.guis.guis", true);
        boolean inv  = plugin.getConfig().getBoolean("translation.guis.inventory", true);
        boolean hot  = plugin.getConfig().getBoolean("translation.guis.hotbar", true);
        if (windowId == 0)
            return ((slot >= 36 && slot <= 44) || slot == 45) ? hot : inv;
        return guis;
    }


    public void shutdown() {
        if (packetListener != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
            packetListener = null;
        }

        pendingV2.clear();
        translationCache.clear();
    }

    private static LegacyComponentSerializer legacySerializer() { return LegacyComponentSerializer.legacySection(); }
    private static GsonComponentSerializer   gsonSerializer()   { return GsonComponentSerializer.gson(); }
}