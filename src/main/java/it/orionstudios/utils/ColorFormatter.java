package it.orionstudios.utils;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ColorFormatter {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final MiniMessage MINI_MESSAGE_SAFE = MiniMessage.builder()
            .tags(TagResolver.builder()
                    .resolver(StandardTags.color())
                    .resolver(StandardTags.decorations())
                    .resolver(StandardTags.gradient())
                    .resolver(StandardTags.rainbow())
                    .resolver(StandardTags.reset())
                    .build())
            .build();
    public static final Pattern HEX_PATTERN =
            Pattern.compile("&?#([A-Fa-f0-9]{6})");
    private static final Map<Character, String> LEGACY_MAP = Map.ofEntries(
            Map.entry('0', "black"),
            Map.entry('1', "dark_blue"),
            Map.entry('2', "dark_green"),
            Map.entry('3', "dark_aqua"),
            Map.entry('4', "dark_red"),
            Map.entry('5', "dark_purple"),
            Map.entry('6', "gold"),
            Map.entry('7', "gray"),
            Map.entry('8', "dark_gray"),
            Map.entry('9', "blue"),
            Map.entry('a', "green"),
            Map.entry('b', "aqua"),
            Map.entry('c', "red"),
            Map.entry('d', "light_purple"),
            Map.entry('e', "yellow"),
            Map.entry('f', "white"),
            Map.entry('k', "obfuscated"),
            Map.entry('l', "bold"),
            Map.entry('m', "strikethrough"),
            Map.entry('n', "underlined"),
            Map.entry('o', "italic"),
            Map.entry('r', "reset")
    );

    public static final Pattern LEGACY_PATTERN =
            Pattern.compile("[&§]([0-9a-fA-Fk-orK-OR])");
    public static Component format(String text) {
        return parse(text, MINI_MESSAGE);
    }
    public static Component formatSafe(String text) {
        return parse(text, MINI_MESSAGE_SAFE);
    }
    public static String strip(String text) {
        if (text == null) return "";
        return PlainTextComponentSerializer.plainText().serialize(format(text));
    }

    private static Component parse(String text, MiniMessage mm) {
        if (text == null || text.isEmpty()) return Component.empty();
        text = convertHex(text);
        text = convertLegacy(text);
        return mm.deserialize(text);
    }
    private static String convertHex(String text) {
        Matcher matcher = HEX_PATTERN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(sb, "<color:#" + matcher.group(1) + ">");
        }
        matcher.appendTail(sb);
        return sb.toString();
    }
    private static String convertLegacy(String text) {
        Matcher matcher = LEGACY_PATTERN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            char code = Character.toLowerCase(matcher.group(1).charAt(0));
            String tag = LEGACY_MAP.get(code);
            if (tag == null) {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group(0)));
            } else if (tag.equals("reset")) {
                matcher.appendReplacement(sb, "<reset>");
            } else {
                matcher.appendReplacement(sb, "<" + tag + ">");
            }
        }
        matcher.appendTail(sb);
        return sb.toString();
    }
}