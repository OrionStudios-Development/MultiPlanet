
package it.orionstudios.listeners;

import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.translations.cache.TranslationCache;
import it.orionstudios.utils.ColorFormatter;
import it.orionstudios.utils.PluginNameProtector;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.chat.ChatType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSystemChatMessage;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDisguisedChat;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.UUID;
import org.bukkit.Bukkit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PacketListener {

    private final MultiPlanet plugin;
    private final DatabaseManager database;
    private final TranslationCache cache;
    private final Map<TranslationCache.Key, CompletableFuture<String>> inFlight = new ConcurrentHashMap<>();
    /**
     * Virtual threads: the translation chain blocks on HTTP and on the cache, and a fixed pool of
     * four workers meant one slow provider call stalled the chat of every player on the server.
     */
    private final ExecutorService packetWorkers = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("MultiPlanet-PacketWorker-", 0).factory());
    private final Map<UUID, CompletableFuture<Void>> playerQueues = new ConcurrentHashMap<>();
    private final Map<String, Long> outgoingBypass = new ConcurrentHashMap<>();
    private static final long BYPASS_TTL_NANOS = TimeUnit.SECONDS.toNanos(5);
    private static final String CACHE_REVISION = "packet-plugin-colorfix-v8";
    private static final LegacyComponentSerializer LEGACY_HEX =
            LegacyComponentSerializer.builder().character('§').hexColors().build();
    private static final Pattern COLOR_PATTERN =
            Pattern.compile("(?i)§x(§[0-9a-f]){6}|§[0-9a-fk-orx]");
    private static final Pattern URL_PATTERN = Pattern.compile(
            "((https?|ftp|gopher|telnet|file):((//)|(\\\\))+[\\w\\d:#@%/;$()~_?\\+-=\\\\\\.&]*)"
    );
    private PacketListenerAbstract packetListener;
    private static final class PacketData {
        private Component component;
        private final boolean systemChat;
        private final boolean overlay;
        private final ChatType.Bound chatFormatting;

        private PacketData(Component component, boolean systemChat, boolean overlay, ChatType.Bound chatFormatting) {
            this.component = component;
            this.systemChat = systemChat;
            this.overlay = overlay;
            this.chatFormatting = chatFormatting;
        }
    }
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile(
            "%[A-Za-z0-9_:.#-]+%|\\$\\{[^}\\s]+}|\\{[A-Za-z0-9_:.#/-]+}"
    );
    private static final String PLACEHOLDER_TOKEN_PREFIX = "MPPLACEHOLDERKEEPX";
    private static final String PLACEHOLDER_TOKEN_SUFFIX = "XEND";
    private static final String STYLE_OPEN_PREFIX = "MPSTYLEOPENX";
    private static final String STYLE_CLOSE_PREFIX = "MPSTYLECLOSEX";
    private static final String STYLE_TOKEN_SUFFIX = "XEND";
    private static final Pattern COLOR_SLOT = Pattern.compile("\\{\\d+}|MPSTYLE(?:OPEN|CLOSE)X\\d+XEND");

    public PacketListener(MultiPlanet plugin, DatabaseManager db) {
        this.plugin = plugin;
        this.database = db;
        this.cache = plugin.getCache();
    }

    public void register() {
        boolean holograms = plugin.getConfig().getBoolean("translation.holograms", true);
        boolean tabScoreboard = plugin.getConfig().getBoolean("translation.tab_scoreboard", true);
        boolean inv = plugin.getConfig().getBoolean("translation.guis.inventory", true);
        boolean hotbar = plugin.getConfig().getBoolean("translation.guis.hotbar", true);
        boolean guis = plugin.getConfig().getBoolean("translation.guis.guis", true);
        boolean chat = plugin.getConfig().getBoolean("translation.chat", true);

        if (!holograms && !tabScoreboard && !inv && !hotbar && !guis && !chat) {
            return;
        }

        packetListener = new PacketListenerAbstract(PacketListenerPriority.HIGHEST) {
            @Override
            public void onPacketSend(PacketSendEvent event) {
                if (event.getPacketType() != PacketType.Play.Server.SYSTEM_CHAT_MESSAGE
                        && event.getPacketType() != PacketType.Play.Server.DISGUISED_CHAT) {
                    return;
                }

                dispatch(event);
            }
        };

        PacketEvents.getAPI().getEventManager().registerListener(packetListener);
    }

    public void shutdown() {
        if (packetListener != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
            packetListener = null;
        }
        outgoingBypass.clear();
        packetWorkers.shutdownNow();
        playerQueues.clear();
    }

    private void dispatch(PacketSendEvent event) {
        if (!anyTranslationEnabled() || !plugin.isEnabled()) return;

        if (!(event.getPlayer() instanceof Player player) || !player.isOnline()) return;

        boolean systemChat = event.getPacketType() == PacketType.Play.Server.SYSTEM_CHAT_MESSAGE;
        boolean disguisedChat = event.getPacketType() == PacketType.Play.Server.DISGUISED_CHAT;

        if (!systemChat && !disguisedChat) return;

        PacketData original;

        try {
            if (systemChat) {
                WrapperPlayServerSystemChatMessage wrapper = new WrapperPlayServerSystemChatMessage(event);
                original = new PacketData(
                        wrapper.getMessage(),
                        true,
                        wrapper.isOverlay(),
                        null
                );
            } else {
                WrapperPlayServerDisguisedChat wrapper = new WrapperPlayServerDisguisedChat(event);
                original = new PacketData(
                        wrapper.getMessage(),
                        false,
                        false,
                        wrapper.getChatFormatting()
                );
            }
        } catch (Exception error) {
            plugin.logDebug("[PACKET] Reading error: " + error.getMessage(), "ERROR");
            return;
        }

        if (original.component == null) return;

        if (consumeOutgoing(
                player.getUniqueId(),
                event.getPacketType().toString(),
                original.component
        )) {
            return;
        }

        UUID playerId = player.getUniqueId();
        // netty thread: RAM only, the database is never touched here
        String language = database.getPlayerLanguageCached(playerId);

        event.setCancelled(true);

        try {
            playerQueues.compute(playerId, (id, previous) -> {
                CompletableFuture<Void> base = previous == null
                        ? CompletableFuture.completedFuture(null)
                        : previous;

                CompletableFuture<Void> next = base.handle((unused, error) -> null)
                        .thenRunAsync(() -> {
                            try {
                                PacketData translated = new PacketData(
                                        original.component,
                                        original.systemChat,
                                        original.overlay,
                                        original.chatFormatting
                                );

                                translatePacket(translated, language);

                                if (!plugin.isEnabled()) return;

                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    Player target = Bukkit.getPlayer(id);
                                    if (target == null || !target.isOnline()) return;

                                    try {
                                        if (translated.systemChat) {
                                            WrapperPlayServerSystemChatMessage packet =
                                                    new WrapperPlayServerSystemChatMessage(
                                                            translated.overlay,
                                                            translated.component
                                                    );

                                            rememberOutgoing(
                                                    id,
                                                    PacketType.Play.Server.SYSTEM_CHAT_MESSAGE.toString(),
                                                    translated.component
                                            );

                                            PacketEvents.getAPI().getPlayerManager().sendPacket(target, packet);
                                        } else {
                                            WrapperPlayServerDisguisedChat packet =
                                                    new WrapperPlayServerDisguisedChat(
                                                            translated.component,
                                                            translated.chatFormatting
                                                    );

                                            rememberOutgoing(
                                                    id,
                                                    PacketType.Play.Server.DISGUISED_CHAT.toString(),
                                                    translated.component
                                            );

                                            PacketEvents.getAPI().getPlayerManager().sendPacket(target, packet);
                                        }
                                    } catch (Exception error) {
                                        plugin.logDebug("[PACKET] Sending error: " + error.getMessage(), "ERROR");
                                    }
                                });
                            } catch (Exception error) {
                                plugin.logDebug("[PACKET] Async error: " + error.getMessage(), "ERROR");
                            }
                        }, packetWorkers);

                next.whenComplete((unused, error) -> playerQueues.remove(id, next));
                return next;
            });
        } catch (RejectedExecutionException error) {
            event.setCancelled(false);
        }
    }

    private void translatePacket(PacketData packet, String language) {
        String json = extractJson(packet);
        if (json == null || json.isBlank()) return;

        try {
            Component originalComponent = GsonComponentSerializer.gson().deserialize(json);
            if (containsInteractiveComponent(originalComponent)) {
                String targetLang = language;
                Component translatedTree = translateInteractiveTree(originalComponent, targetLang);
                if (!translatedTree.equals(originalComponent)) {
                    injectJson(packet, GsonComponentSerializer.gson().serialize(translatedTree));
                }
                return;
            }

            String legacyText = LEGACY_HEX.serialize(originalComponent);

            if (legacyText.isBlank()) return;
            if (isSystemMessage(legacyText)) return;
            if (legacyText.contains("multiplanet_translate")) return;

            boolean holograms    = plugin.getConfig().getBoolean("translation.holograms", true);
            boolean tabScoreboard = plugin.getConfig().getBoolean("translation.tab_scoreboard", true);
            if (!holograms    && (legacyText.contains("Hologram") || legacyText.contains("§h"))) return;
            if (!tabScoreboard && (legacyText.contains("══") || legacyText.contains("||"))) return;

            String targetLang = language;

            String plainText = ColorFormatter.strip(legacyText);
            if (plainText.isBlank()) return;

            List<String> colorCodes = new ArrayList<>();
            Matcher matcher = COLOR_PATTERN.matcher(legacyText);
            StringBuilder maskedBuilder = new StringBuilder();
            int lastEnd = 0, idx = 0;

            while (matcher.find()) {
                maskedBuilder.append(legacyText, lastEnd, matcher.start());
                colorCodes.add(matcher.group());
                maskedBuilder.append("{").append(idx++).append("}");
                lastEnd = matcher.end();
            }
            maskedBuilder.append(legacyText.substring(lastEnd));
            String textToTranslate = maskedBuilder.toString();

            if (textToTranslate.trim().isBlank()) return;

            LinkMask protectedLinks = protectLinksAcrossColors(textToTranslate);
            NameMask protectedText = protectNamesAcrossColors(protectedLinks.text());
            plugin.logDebug("[PACKET MESSAGE] lang=" + targetLang + " snapshot=" + PluginNameProtector.getProtectedPluginNames().size() + " matched=" + protectedText.protectedCount() + " names=" + protectedText.protectedNames() + " masked=" + debugText(protectedText.text()), "PROTECT");
            String translated = translateCached(protectedText.text(), targetLang, "MESSAGE",
                    () -> plugin.getTranslationEngine().translate("auto", targetLang, protectedText.text())).join();

            if (translated == null || translated.isBlank()) return;
            plugin.logDebug("[PACKET MESSAGE] provider=" + debugText(translated), "PROTECT");
            translated = protectedText.restore(translated);
            if (translated == null) {
                plugin.logDebug("[PACKET MESSAGE] protected plugin token lost; keeping original", "PROTECT");
                return;
            }
            plugin.logDebug("[PACKET MESSAGE] restored=" + debugText(translated), "PROTECT");
            if (translated.equalsIgnoreCase(textToTranslate)) return;

            translated = translated.replaceAll("\\{\\s*(\\d+)\\s*}", "{$1}");
            for (int i = 0; i < colorCodes.size(); i++) {
                translated = translated.replace("{" + i + "}", colorCodes.get(i));
            }

            Component translatedComponent = LEGACY_HEX.deserialize(translated);

            if (originalComponent.hoverEvent() != null) {
                translatedComponent = translatedComponent.hoverEvent(originalComponent.hoverEvent());
            }
            if (originalComponent.clickEvent() != null) {
                translatedComponent = translatedComponent.clickEvent(originalComponent.clickEvent());
            }

            translatedComponent = translatedComponent.replaceText(config -> config.match(URL_PATTERN)
                    .replacement(url -> url.clickEvent(ClickEvent.openUrl(url.content()))));

            String translatedJson = GsonComponentSerializer.gson().serialize(translatedComponent);
            injectJson(packet, translatedJson);

        } catch (Exception e) {
            plugin.logDebug("[PACKET] Error: " + e.getMessage(), "ERROR");
        }
    }

    private static final class NameMask {
        private final String text;
        private final Map<String, String> originals;
        private final List<String> names;
        NameMask(String text, Map<String, String> originals, List<String> names) {
            this.text = text;
            this.originals = originals;
            this.names = names;
        }
        String text() { return text; }
        int protectedCount() { return originals.size(); }
        List<String> protectedNames() { return names; }
        String restore(String translated) {
            if (translated == null) return null;
            String result = translated;
            for (Map.Entry<String, String> entry : originals.entrySet()) {
                if (!result.toLowerCase(Locale.ROOT).contains(entry.getKey().toLowerCase(Locale.ROOT))) return null;
                result = result.replaceAll("(?i)" + Pattern.quote(entry.getKey()),
                        Matcher.quoteReplacement(entry.getValue()));
            }
            return result;
        }
    }
    private static final class LinkMask {
        private final String text;
        private final Map<String, String> originals;

        private LinkMask(String text, Map<String, String> originals) {
            this.text = text;
            this.originals = originals;
        }

        private String text() {
            return text;
        }

        private String restore(String translated) {
            if (translated == null) return null;

            for (Map.Entry<String, String> entry : originals.entrySet()) {
                if (!translated.contains(entry.getKey())) return null;
                translated = translated.replace(entry.getKey(), entry.getValue());
            }

            return translated;
        }
    }

    private List<String> protectedNameCandidates() {
        List<String> names = new ArrayList<>(PluginNameProtector.getProtectedPluginNames());
        names.add("FAWE");
        names.sort((a, b) -> Integer.compare(b.length(), a.length()));
        return names;
    }

    private NameMask protectNamesAcrossColors(String source) {
        if (source == null || source.isEmpty()) return new NameMask(source, Map.of(), List.of());
        StringBuilder clean = new StringBuilder();
        List<Integer> starts = new ArrayList<>();
        List<Integer> ends = new ArrayList<>();
        Matcher slots = COLOR_SLOT.matcher(source);
        int cursor = 0;
        while (cursor < source.length()) {
            slots.region(cursor, source.length());
            if (slots.lookingAt()) {
                cursor = slots.end();
                continue;
            }
            starts.add(cursor);
            clean.append(source.charAt(cursor));
            ends.add(++cursor);
        }
        List<int[]> spans = new ArrayList<>();
        List<String> names = new ArrayList<>();
        boolean[] occupied = new boolean[clean.length()];
        for (String name : protectedNameCandidates()) {
            if (name == null || name.isBlank()) continue;
            Pattern pattern = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}_])" + Pattern.quote(name) + "(?![\\p{L}\\p{N}_])");
            Matcher matcher = pattern.matcher(clean);
            while (matcher.find()) {
                boolean overlap = false;
                for (int j = matcher.start(); j < matcher.end(); j++) if (occupied[j]) { overlap = true; break; }
                if (overlap) continue;
                for (int j = matcher.start(); j < matcher.end(); j++) occupied[j] = true;
                spans.add(new int[]{starts.get(matcher.start()), ends.get(matcher.end() - 1)});
                names.add(clean.substring(matcher.start(), matcher.end()));
            }
        }
        if (spans.isEmpty()) return new NameMask(source, Map.of(), List.of());
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < spans.size(); i++) order.add(i);
        order.sort((a, b) -> Integer.compare(spans.get(a)[0], spans.get(b)[0]));
        StringBuilder output = new StringBuilder();
        Map<String, String> originals = new LinkedHashMap<>();
        List<String> matched = new ArrayList<>();
        int last = 0;
        for (int i : order) {
            int[] span = spans.get(i);
            if (span[0] < last) continue;
            output.append(source, last, span[0]);
            String token = "\uE000" + originals.size() + "\uE001";
            originals.put(token, source.substring(span[0], span[1]));
            matched.add(names.get(i));
            output.append(token);
            last = span[1];
        }
        output.append(source, last, source.length());
        return new NameMask(output.toString(), originals, matched);
    }

    private MaskedText maskPlaceholders(String input) {
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(input);
        StringBuffer output = new StringBuffer();
        List<String> originals = new ArrayList<>();
        while (matcher.find()) {
            int index = originals.size();
            originals.add(matcher.group());
            String token = PLACEHOLDER_TOKEN_PREFIX + index + PLACEHOLDER_TOKEN_SUFFIX;
            matcher.appendReplacement(output, Matcher.quoteReplacement(token));
        }
        matcher.appendTail(output);
        return new MaskedText(output.toString(), originals);
    }

    private static final class MaskedText {
        private final String text;
        private final List<String> originals;

        private MaskedText(String text, List<String> originals) {
            this.text = text;
            this.originals = originals;
        }

        private String text() { return text; }

        private String restore(String translated) {
            if (translated == null || originals.isEmpty()) return translated;
            String result = translated;
            for (int i = 0; i < originals.size(); i++) {
                String token = PLACEHOLDER_TOKEN_PREFIX + i + PLACEHOLDER_TOKEN_SUFFIX;
                result = result.replaceAll("(?i)" + Pattern.quote(token), Matcher.quoteReplacement(originals.get(i)));
            }
            return result;
        }
    }

    private LinkMask protectLinksAcrossColors(String source) {
        if (source == null || source.isEmpty()) {
            return new LinkMask(source, Map.of());
        }

        StringBuilder clean = new StringBuilder();
        List<Integer> starts = new ArrayList<>();
        List<Integer> ends = new ArrayList<>();

        Matcher slots = COLOR_SLOT.matcher(source);
        int cursor = 0;

        while (cursor < source.length()) {
            slots.region(cursor, source.length());

            if (slots.lookingAt()) {
                cursor = slots.end();
                continue;
            }

            starts.add(cursor);
            clean.append(source.charAt(cursor));
            ends.add(++cursor);
        }

        Matcher matcher = URL_PATTERN.matcher(clean);
        List<int[]> spans = new ArrayList<>();

        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();

            while (end > start && ".,!?;:".indexOf(clean.charAt(end - 1)) >= 0) {
                end--;
            }

            if (end > start) {
                spans.add(new int[]{
                        starts.get(start),
                        ends.get(end - 1)
                });
            }
        }

        if (spans.isEmpty()) {
            return new LinkMask(source, Map.of());
        }

        StringBuilder output = new StringBuilder();
        Map<String, String> originals = new LinkedHashMap<>();

        spans.sort((a, b) -> Integer.compare(a[0], b[0]));

        int last = 0;

        for (int[] span : spans) {
            if (span[0] < last) continue;

            output.append(source, last, span[0]);

            String token = "\uE002" + originals.size() + "\uE003";
            originals.put(token, source.substring(span[0], span[1]));

            output.append(token);
            last = span[1];
        }

        output.append(source, last, source.length());

        return new LinkMask(output.toString(), originals);
    }

    private boolean containsInteractiveComponent(Component component) {
        if (component.hoverEvent() != null || component.clickEvent() != null) return true;
        for (Component child : component.children()) {
            if (containsInteractiveComponent(child)) return true;
        }
        return false;
    }
    private Component translateInteractiveTree(Component component, String targetLang) {
        Map<String, CompletableFuture<String>> pending = new LinkedHashMap<>();
        collectInteractiveTranslations(component, targetLang, pending);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        return rebuildInteractiveTree(component, targetLang, pending, deadline);
    }

    private void collectInteractiveTranslations(Component component, String targetLang, Map<String, CompletableFuture<String>> pending) {
        if (component instanceof TextComponent textComponent
                && (component.hoverEvent() != null || component.clickEvent() != null
                || component.children().isEmpty())) {
            String content = textComponent.content();
            if (content != null && !content.isBlank() && content.matches("(?s).*\\p{L}.*")
                    && !content.contains("multiplanet_translate")) {
                int start = 0;
                int end = content.length();
                while (start < end && Character.isWhitespace(content.charAt(start))) start++;
                while (end > start && Character.isWhitespace(content.charAt(end - 1))) end--;
                String coreText = content.substring(start, end);
                if (!coreText.isBlank() && coreText.matches("(?s).*\\p{L}.*")) {
                    pending.computeIfAbsent(coreText, key -> translateInteractiveCore(key, targetLang));
                }
            }
        }

        HoverEvent<?> hoverEvent = component.hoverEvent();
        if (hoverEvent != null && hoverEvent.action() == HoverEvent.Action.SHOW_TEXT) {
            Object hoverValue = hoverEvent.value();
            if (hoverValue instanceof Component hoverText) {
                collectInteractiveTranslations(hoverText, targetLang, pending);
            }
        }
        collectInteractiveChildren(component.children(), targetLang, pending);
    }

    private void collectInteractiveChildren(List<Component> children, String targetLang,
                                            Map<String, CompletableFuture<String>> pending) {
        int i = 0;
        while (i < children.size()) {
            if (!isGroupableText(children.get(i))) {
                collectInteractiveTranslations(children.get(i), targetLang, pending);
                i++;
                continue;
            }
            int end = i + 1;
            while (end < children.size() && isGroupableText(children.get(end))) end++;
            List<TextComponent> run = textRun(children, i, end);
            if (run.size() > 1 && run.stream().anyMatch(t -> t.content().matches("(?s).*\\p{L}.*"))) {
                String key = styledGroupKey(run);
                pending.computeIfAbsent(key, ignored -> translateStyledGroup(run, targetLang));
            } else {
                for (int j = i; j < end; j++) collectInteractiveTranslations(children.get(j), targetLang, pending);
            }
            i = end;
        }
    }

    private boolean isGroupableText(Component component) {
        return component instanceof TextComponent text
                && component.hoverEvent() == null && component.clickEvent() == null
                && component.children().isEmpty() && text.content() != null
                && !text.content().contains("multiplanet_translate");
    }

    private List<TextComponent> textRun(List<Component> children, int start, int end) {
        List<TextComponent> result = new ArrayList<>(end - start);
        for (int i = start; i < end; i++) result.add((TextComponent) children.get(i));
        return result;
    }

    private String styledGroupKey(List<TextComponent> run) {
        StringBuilder key = new StringBuilder("MP_STYLED_GROUP:");
        for (TextComponent part : run) {
            String content = part.content();
            key.append(content.length()).append(':').append(content).append('|');
        }
        return key.toString();
    }

    private String styledGroupMarkedText(List<TextComponent> run) {
        StringBuilder marked = new StringBuilder();
        for (int i = 0; i < run.size(); i++) {
            marked.append(STYLE_OPEN_PREFIX).append(i).append(STYLE_TOKEN_SUFFIX)
                    .append(run.get(i).content())
                    .append(STYLE_CLOSE_PREFIX).append(i).append(STYLE_TOKEN_SUFFIX);
        }
        return marked.toString();
    }

    private CompletableFuture<String> translateStyledGroup(List<TextComponent> run, String targetLang) {
        String original = styledGroupMarkedText(run);

        MaskedText placeholders = maskPlaceholders(original);
        LinkMask links = protectLinksAcrossColors(placeholders.text());
        NameMask names = protectNamesAcrossColors(links.text());

        String probe = names.text()
                .replaceAll("\uE000\\d+\uE001", " ")
                .replaceAll("\uE002\\d+\uE003", " ")
                .replaceAll("(?i)MPPLACEHOLDERKEEPX\\d+XEND", " ")
                .replaceAll("MPSTYLE(?:OPEN|CLOSE)X\\d+XEND", " ")
                .replaceAll("[\\p{P}\\p{S}\\p{N}\\s]+", " ");

        if (!probe.matches("(?s).*\\p{L}{2,}.*")) {
            return CompletableFuture.completedFuture(original);
        }

        return translateCached(
                names.text(),
                targetLang,
                "INTERACTIVE_GROUP",
                () -> plugin.getTranslationEngine().translate("auto", targetLang, names.text())
        ).thenApply(translated -> {
            if (translated == null || translated.isBlank()) return original;

            translated = names.restore(translated);
            if (translated == null) return original;

            translated = links.restore(translated);
            if (translated == null) return original;

            translated = placeholders.restore(translated);
            if (translated == null) return original;

            if (!hasExpectedStyleTokens(translated, run.size())) {
                plugin.logDebug("[PACKET STYLED] Style markers were lost; keeping original text", "PROTECT");
                return original;
            }

            plugin.logDebug("[PACKET STYLED] Translation completed: " + debugText(translated), "PROTECT");
            return translated;
        }).exceptionally(error -> {
            plugin.logDebug("[PACKET STYLED] Error: " + error.getMessage(), "ERROR");
            return original;
        });
    }

    private boolean hasExpectedStyleTokens(String text, int count) {
        int cursor = 0;
        for (int i = 0; i < count; i++) {
            String open = STYLE_OPEN_PREFIX + i + STYLE_TOKEN_SUFFIX;
            String close = STYLE_CLOSE_PREFIX + i + STYLE_TOKEN_SUFFIX;
            int openAt = text.indexOf(open, cursor);
            if (openAt < 0) return false;
            int closeAt = text.indexOf(close, openAt + open.length());
            if (closeAt < 0) return false;
            cursor = closeAt + close.length();
        }
        return true;
    }

    private CompletableFuture<String> translateInteractiveCore(String coreText, String targetLang) {
        MaskedText maskedPlaceholders = maskPlaceholders(coreText);
        LinkMask protectedLinks = protectLinksAcrossColors(maskedPlaceholders.text());
        NameMask protectedText = protectNamesAcrossColors(protectedLinks.text());
        plugin.logDebug("[PACKET INTERACTIVE] lang=" + targetLang + " matched=" + protectedText.protectedCount() + " names=" + protectedText.protectedNames() + " masked=" + debugText(protectedText.text()), "PROTECT");
        String probe = protectedText.text()
                .replaceAll("\uE000\\d+\uE001", " ")
                .replaceAll("(?i)MPPLUGINKEEPX\\d+XEND", " ")
                .replaceAll("(?i)MPPLACEHOLDERKEEPX\\d+XEND", " ")
                .replaceAll("[\\p{P}\\p{S}\\p{N}\\s]+", " ");
        if (!probe.matches("(?s).*\\p{L}{2,}.*")) {
            return CompletableFuture.completedFuture(coreText);
        }

        try {
            return translateCached(protectedText.text(), targetLang, "INTERACTIVE",
                    () -> plugin.getTranslationEngine().translate("auto", targetLang, protectedText.text()))
                    .thenApply(translated -> {
                        if (translated == null || translated.isBlank()) return coreText;
                        plugin.logDebug("[PACKET INTERACTIVE] provider=" + debugText(translated), "PROTECT");
                        translated = protectedText.restore(translated);
                        if (translated == null) return coreText;
                        translated = protectedLinks.restore(translated);
                        if (translated == null) return coreText;
                        translated = maskedPlaceholders.restore(translated);
                        plugin.logDebug("[PACKET INTERACTIVE] restored=" + debugText(translated), "PROTECT");
                        return translated == null || translated.isBlank() ? coreText : translated.strip();
                    })
                    .exceptionally(ex -> {
                        plugin.logDebug("[PACKET] Interactive node translation failed: " + ex.getMessage(), "DEBUG");
                        return coreText;
                    });
        } catch (Exception ex) {
            plugin.logDebug("[PACKET] Failed to start interactive node translation: " + ex.getMessage(), "DEBUG");
            return CompletableFuture.completedFuture(coreText);
        }
    }

    private Component rebuildInteractiveTree(Component component, String targetLang,
                                             Map<String, CompletableFuture<String>> pending,
                                             long deadlineNanos) {
        Component result = component;

        if (component instanceof TextComponent textComponent) {
            String content = textComponent.content();
            if (content != null && !content.isBlank() && content.matches("(?s).*\\p{L}.*")
                    && !content.contains("multiplanet_translate")) {
                int start = 0;
                int end = content.length();
                while (start < end && Character.isWhitespace(content.charAt(start))) start++;
                while (end > start && Character.isWhitespace(content.charAt(end - 1))) end--;
                String leadingWhitespace = content.substring(0, start);
                String coreText = content.substring(start, end);
                String trailingWhitespace = content.substring(end);
                CompletableFuture<String> future = pending.get(coreText);
                if (future != null && !coreText.isBlank()) {
                    try {
                        long remaining = deadlineNanos - System.nanoTime();
                        if (remaining > 0) {
                            String translated = future.get(remaining, TimeUnit.NANOSECONDS);
                            if (translated != null && !translated.isBlank()) {
                                result = textComponent.content(leadingWhitespace + translated.strip() + trailingWhitespace);
                            }
                        }
                    } catch (Exception ex) {
                        plugin.logDebug("[PACKET] Interactive translation timed out: " + coreText, "DEBUG");
                    }
                }
            }
        }

        HoverEvent<?> hoverEvent = component.hoverEvent();
        if (hoverEvent != null && hoverEvent.action() == HoverEvent.Action.SHOW_TEXT) {
            Object hoverValue = hoverEvent.value();
            if (hoverValue instanceof Component hoverText) {
                Component translatedHover = rebuildInteractiveTree(hoverText, targetLang, pending, deadlineNanos);
                if (!translatedHover.equals(hoverText)) {
                    result = result.hoverEvent(HoverEvent.showText(translatedHover));
                }
            }
        }

        if (!component.children().isEmpty()) {
            result = result.children(rebuildInteractiveChildren(component.children(), targetLang, pending, deadlineNanos));
        }
        return result;
    }

    private List<Component> rebuildInteractiveChildren(List<Component> children, String targetLang,
                                                       Map<String, CompletableFuture<String>> pending,
                                                       long deadlineNanos) {
        List<Component> output = new ArrayList<>(children);
        int i = 0;
        while (i < children.size()) {
            if (!isGroupableText(children.get(i))) {
                output.set(i, rebuildInteractiveTree(children.get(i), targetLang, pending, deadlineNanos));
                i++;
                continue;
            }
            int end = i + 1;
            while (end < children.size() && isGroupableText(children.get(end))) end++;
            List<TextComponent> run = textRun(children, i, end);
            if (run.size() > 1 && run.stream().anyMatch(t -> t.content().matches("(?s).*\\p{L}.*"))) {
                String key = styledGroupKey(run);
                CompletableFuture<String> future = pending.get(key);
                if (future != null) {
                    try {
                        long remaining = deadlineNanos - System.nanoTime();
                        if (remaining > 0) {
                            String translatedMarked = future.get(remaining, TimeUnit.NANOSECONDS);
                            List<String> segments = extractStyledSegments(translatedMarked, run.size());
                            if (segments != null) {
                                for (int j = 0; j < run.size(); j++) {
                                    output.set(i + j, run.get(j).content(segments.get(j)));
                                }
                            }
                        }
                    } catch (Exception ex) {
                        plugin.logDebug("[PACKET] Multicolor sentence translation timed out: " + key, "DEBUG");
                    }
                }
            } else {
                for (int j = i; j < end; j++) {
                    output.set(j, rebuildInteractiveTree(children.get(j), targetLang, pending, deadlineNanos));
                }
            }
            i = end;
        }
        return output;
    }

    private List<String> extractStyledSegments(String translated, int count) {
        if (translated == null || !hasExpectedStyleTokens(translated, count)) return null;
        List<String> segments = new ArrayList<>(count);
        int cursor = 0;
        for (int i = 0; i < count; i++) {
            String open = STYLE_OPEN_PREFIX + i + STYLE_TOKEN_SUFFIX;
            String close = STYLE_CLOSE_PREFIX + i + STYLE_TOKEN_SUFFIX;
            int openAt = translated.indexOf(open, cursor);
            if (openAt < 0) return null;
            int contentStart = openAt + open.length();
            int closeAt = translated.indexOf(close, contentStart);
            if (closeAt < 0) return null;
            segments.add(translated.substring(contentStart, closeAt));
            cursor = closeAt + close.length();
        }
        return segments;
    }

    private CompletableFuture<String> translateCached(String source, String language, String context,
                                                      Supplier<CompletableFuture<String>> translation) {
        if (source == null || source.isBlank()) {
            return CompletableFuture.completedFuture(source);
        }

        String target = language == null || language.isBlank()
                ? "en"
                : language.toLowerCase(Locale.ROOT);

        String bypassRevision = plugin.getConfig().getStringList("bypass_words").stream()
                .filter(word -> word != null && !word.isBlank())
                .map(word -> word.toLowerCase(Locale.ROOT).trim())
                .distinct()
                .sorted()
                .toList()
                .toString();

        TranslationCache.Key key = new TranslationCache.Key(
                TranslationCache.Area.CHAT,
                target,
                "PACKET_" + context,
                "global",
                source,
                CACHE_REVISION + "-bypass-" + bypassRevision
        );

        CompletableFuture<String> future = inFlight.computeIfAbsent(key, ignored -> {
            CompletableFuture<String> result = new CompletableFuture<>();

            try {
                cache.lookup(key).whenComplete((stored, lookupError) -> {
                    if (stored != null && !stored.isBlank()) {
                        plugin.logDebug("[PACKET " + context + "] Redis HIT lang=" + target,
                                "PROTECT");
                        result.complete(stored);
                        return;
                    }

                    plugin.logDebug("[PACKET " + context + "] Redis MISS lang=" + target,
                            "PROTECT");

                    if (lookupError != null) {
                        plugin.logDebug("[PACKET] Redis lookup: " + lookupError.getMessage(),
                                "DEBUG");
                    }

                    try {
                        CompletableFuture<String> provider = translation.get();

                        if (provider == null) {
                            result.complete(source);
                            return;
                        }

                        provider.whenComplete((translated, error) -> {
                            if (error != null) {
                                result.completeExceptionally(error);
                                return;
                            }

                            if (translated == null || translated.isBlank()
                                    || translated.equals(source)) {
                                result.complete(source);
                                return;
                            }

                            cache.save(key, translated).whenComplete((unused, saveError) -> {
                                if (saveError != null) {
                                    plugin.logDebug("[PACKET] Redis save: "
                                            + saveError.getMessage(), "DEBUG");
                                }
                            });

                            result.complete(translated);
                        });
                    } catch (Exception error) {
                        result.completeExceptionally(error);
                    }
                });
            } catch (Exception error) {
                result.completeExceptionally(error);
            }

            return result;
        });

        future.whenComplete((value, error) -> inFlight.remove(key, future));

        return future;
    }

    private static String debugText(String text) {
        if (text == null) return "null";
        String compact = text.replace("\n", "\\n").replace("\r", "\\r");
        return compact.length() > 180 ? compact.substring(0, 180) + "..." : compact;
    }

    private boolean anyTranslationEnabled() {
        return plugin.getConfig().getBoolean("translation.holograms", true)
                || plugin.getConfig().getBoolean("translation.tab_scoreboard", true)
                || plugin.getConfig().getBoolean("translation.guis.inventory", true)
                || plugin.getConfig().getBoolean("translation.guis.hotbar", true)
                || plugin.getConfig().getBoolean("translation.guis.guis", true)
                || plugin.getConfig().getBoolean("translation.chat", true);
    }

    private String extractJson(PacketData packet) {
        try {
            return packet.component != null
                    ? GsonComponentSerializer.gson().serialize(packet.component)
                    : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private void injectJson(PacketData packet, String json) {
        try {
            packet.component = GsonComponentSerializer.gson().deserialize(json);
        } catch (Exception ignored) {
        }
    }


    private String packetSignature(UUID playerId, String packetType, Component component) {
        String json = GsonComponentSerializer.gson().serialize(component);
        return playerId + "|" + packetType + "|" + json;
    }

    private boolean consumeOutgoing(UUID playerId, String packetType, Component component) {
        String signature = packetSignature(playerId, packetType, component);
        Long expiry = outgoingBypass.remove(signature);

        if (expiry == null) return false;

        return System.nanoTime() <= expiry;
    }

    private void rememberOutgoing(UUID playerId, String packetType, Component component) {
        long now = System.nanoTime();

        outgoingBypass.entrySet().removeIf(entry -> entry.getValue() < now);

        outgoingBypass.put(
                packetSignature(playerId, packetType, component),
                now + BYPASS_TTL_NANOS
        );
    }


    private boolean isSystemMessage(String text) {
        if (text == null) return true;
        String t = text.toLowerCase();
        return t.startsWith("/") || t.matches("^[0-9]+$") || t.contains("multiplanet_auto");
    }
}
