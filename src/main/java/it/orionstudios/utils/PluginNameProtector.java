package it.orionstudios.utils;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PluginNameProtector {
    private static final String TOKEN_PREFIX = "MPPLUGINKEEPX";
    private static final String TOKEN_SUFFIX = "XEND";
    private static volatile List<String> cachedPluginNames = Collections.emptyList();
    private static volatile boolean initialized = false;
    private static volatile Set<String> extraProtectedNames = Collections.emptySet();

    public static synchronized void setExtraProtectedNames(Set<String> names) {
        extraProtectedNames = Set.copyOf(names);
        refreshPluginNames();
    }

    private PluginNameProtector() {}

    public static ProtectedText protect(String input) {
        if (input == null || input.isEmpty()) return new ProtectedText(input, Collections.emptyMap());

        if (!initialized) refreshPluginNames();
        List<String> names = cachedPluginNames;
        if (names.isEmpty()) return new ProtectedText(input, Collections.emptyMap());
        String result = input;
        Map<String, String> replacements = new LinkedHashMap<>();
        int index = 0;
        for (String name : names) {
            Pattern pattern = Pattern.compile("(?i)(?<![\\p{L}\\p{N}_])" + Pattern.quote(name) + "(?![\\p{L}\\p{N}_])");
            Matcher matcher = pattern.matcher(result);
            StringBuffer buffer = new StringBuffer();
            boolean found = false;
            while (matcher.find()) {
                found = true;
                String token = TOKEN_PREFIX + index++ + TOKEN_SUFFIX;
                replacements.put(token, matcher.group());
                matcher.appendReplacement(buffer, Matcher.quoteReplacement(token));
            }
            if (found) {
                matcher.appendTail(buffer);
                result = buffer.toString();
            }
        }
        return new ProtectedText(result, replacements);
    }


    public static synchronized void refreshPluginNames() {
        List<String> names = new ArrayList<>();
        try {
            for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
                if (plugin == null || !plugin.isEnabled()) continue;
                String name = plugin.getName();
                if (name != null && !name.isBlank() && !names.contains(name)) names.add(name);
            }
            for (String name : extraProtectedNames) {
                if (name != null && !name.isBlank() && !names.contains(name)) names.add(name);
            }
            names.sort(Comparator.comparingInt(String::length).reversed());
            cachedPluginNames = Collections.unmodifiableList(names);
            initialized = true;
        } catch (Throwable ignored) {
        }
    }

    public static List<String> getProtectedPluginNames() {
        if (!initialized) refreshPluginNames();
        return cachedPluginNames;
    }

    public static final class ProtectedText {
        private final String text;
        private final Map<String, String> replacements;

        private ProtectedText(String text, Map<String, String> replacements) {
            this.text = text;
            this.replacements = replacements;
        }

        public String text() { return text; }

        public String restore(String translated) {
            if (translated == null || replacements.isEmpty()) return translated;
            String result = translated;
            for (Map.Entry<String, String> entry : replacements.entrySet()) {
                result = result.replaceAll("(?i)" + Pattern.quote(entry.getKey()), Matcher.quoteReplacement(entry.getValue()));
            }
            return result;
        }
    }
}
