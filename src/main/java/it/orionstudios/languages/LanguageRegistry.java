package it.orionstudios.languages;

import it.orionstudios.MultiPlanet;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Every language MultiPlanet accepts, loaded from languages.yml.
 *
 * <p>Language codes used to be hardcoded in the database layer, in the join detector, in the
 * selection GUI and in the admin command, so a new language meant a new build. They are declared
 * in one file now and every component asks this registry.</p>
 */
public final class LanguageRegistry {

    /** A single language entry. */
    public record Language(String code, String name, boolean enabled, int order,
                           List<String> locales, String itemName, Material material,
                           String texture, List<String> lore) {

        public String displayName() {
            return name == null || name.isBlank() ? code.toUpperCase(Locale.ROOT) : name;
        }
    }

    private static final String FILE_NAME = "languages.yml";

    private final MultiPlanet plugin;

    private volatile Map<String, Language> languages = Map.of();
    private volatile List<String> codes = List.of();

    public LanguageRegistry(MultiPlanet plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), FILE_NAME);

        if (!file.exists()) {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            plugin.saveResource(FILE_NAME, false);
        }

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = yaml.getConfigurationSection("languages");

        Map<String, Language> loaded = new LinkedHashMap<>();

        if (root != null) {
            List<Language> parsed = new ArrayList<>();

            for (String key : root.getKeys(false)) {
                ConfigurationSection section = root.getConfigurationSection(key);
                if (section == null) continue;

                Language language = parse(key.toLowerCase(Locale.ROOT), section);
                if (language.enabled()) parsed.add(language);
            }

            parsed.sort(Comparator.comparingInt(Language::order).thenComparing(Language::code));
            for (Language language : parsed) loaded.put(language.code(), language);
        }

        if (loaded.isEmpty()) {
            plugin.getLogger().warning(FILE_NAME + " has no enabled language: falling back to it, en, es.");
            for (String code : List.of("it", "en", "es")) {
                loaded.put(code, fallback(code));
            }
        }

        this.languages = Map.copyOf(loaded);
        this.codes = List.copyOf(loaded.keySet());

        plugin.getLogger().info("Languages loaded: " + String.join(", ", this.codes));
    }

    private Language parse(String code, ConfigurationSection section) {
        ConfigurationSection item = section.getConfigurationSection("item");

        List<String> locales = section.getStringList("locales");
        if (locales.isEmpty()) locales = List.of(code);

        String materialName = item == null ? "PLAYER_HEAD" : item.getString("material", "PLAYER_HEAD");
        Material material = Material.matchMaterial(materialName == null ? "PLAYER_HEAD" : materialName);
        if (material == null || material == Material.AIR) material = Material.PLAYER_HEAD;

        // the legacy per-language section of config.yml still wins, so servers that customised
        // their heads before languages.yml existed keep their look after the update
        ConfigurationSection legacy = plugin.getConfig()
                .getConfigurationSection("guis.language.system-items.lang-" + code);

        String itemName = item == null ? null : item.getString("name");
        String texture = item == null ? "" : item.getString("texture", "");
        List<String> lore = item == null ? List.of() : item.getStringList("lore");

        if (legacy != null) {
            itemName = legacy.getString("name", itemName);
            texture = legacy.getString("texture", texture);
            if (!legacy.getStringList("lore").isEmpty()) lore = legacy.getStringList("lore");
        }

        if (itemName == null || itemName.isBlank()) itemName = "&f&l" + code.toUpperCase(Locale.ROOT);

        List<String> normalizedLocales = new ArrayList<>();
        for (String locale : locales) {
            if (locale == null || locale.isBlank()) continue;
            normalizedLocales.add(locale.toLowerCase(Locale.ROOT).replace('-', '_'));
        }
        if (normalizedLocales.isEmpty()) normalizedLocales.add(code);

        return new Language(
                code,
                section.getString("name", code.toUpperCase(Locale.ROOT)),
                section.getBoolean("enabled", true),
                section.getInt("order", 100),
                List.copyOf(normalizedLocales),
                itemName,
                material,
                texture == null ? "" : texture,
                List.copyOf(lore)
        );
    }

    private Language fallback(String code) {
        return new Language(code, code.toUpperCase(Locale.ROOT), true, 100, List.of(code),
                "&f&l" + code.toUpperCase(Locale.ROOT), Material.PLAYER_HEAD, "", List.of());
    }

    /** Enabled language codes, in GUI order. */
    public List<String> codes() {
        return codes;
    }

    public List<Language> all() {
        List<Language> values = new ArrayList<>();
        for (String code : codes) values.add(languages.get(code));
        return values;
    }

    public boolean isSupported(String code) {
        return code != null && languages.containsKey(code.toLowerCase(Locale.ROOT));
    }

    public Language get(String code) {
        return code == null ? null : languages.get(code.toLowerCase(Locale.ROOT));
    }

    public String displayName(String code) {
        Language language = get(code);
        return language == null
                ? (code == null ? "?" : code.toUpperCase(Locale.ROOT))
                : language.displayName();
    }

    /** The language used until a player picks one. */
    public String defaultLanguage() {
        String value = plugin.getConfig().getString("default-language", "en");
        if (value != null && isSupported(value)) return value.toLowerCase(Locale.ROOT);

        if (value != null && !value.isBlank() && !codes.isEmpty()) {
            plugin.getLogger().warning("default-language \"" + value + "\" is not declared in "
                    + FILE_NAME + ": using " + codes.get(0) + ".");
        }
        return codes.isEmpty() ? "en" : codes.get(0);
    }

    /**
     * Language the server itself is written in. Messages already in this language are not sent to
     * the provider, which saves a call per message. "auto" disables the shortcut.
     */
    public String sourceLanguage() {
        String value = plugin.getConfig().getString("source-language", "en");
        return value == null || value.isBlank() ? "auto" : value.toLowerCase(Locale.ROOT);
    }

    public boolean isSourceLanguage(String code) {
        if (code == null) return false;
        String source = sourceLanguage();
        return !source.equals("auto") && source.equalsIgnoreCase(code);
    }

    /** Maps a Minecraft client locale such as "it_it" to a declared language. */
    public String fromClientLocale(String locale) {
        if (locale == null || locale.isBlank()) return null;

        String normalized = locale.toLowerCase(Locale.ROOT).replace('-', '_');

        for (Language language : all()) {
            for (String candidate : language.locales()) {
                if (normalized.equals(candidate) || normalized.startsWith(candidate + "_")) {
                    return language.code();
                }
            }
        }

        // "it_ch" with only "it" declared, or a plain "it"
        for (Language language : all()) {
            for (String candidate : language.locales()) {
                if (normalized.startsWith(candidate)) return language.code();
            }
        }
        return null;
    }
}
