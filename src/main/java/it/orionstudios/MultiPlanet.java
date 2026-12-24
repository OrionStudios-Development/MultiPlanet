package it.orionstudios;

import eu.decentsoftware.holograms.api.holograms.HologramManager;
import it.orionstudios.commands.LanguageCommand;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.extensions.internal.ExtensionManager;
import it.orionstudios.guis.ConfirmGuiListener;
import it.orionstudios.guis.LanguageGui;
import it.orionstudios.languages.LanguageRegistry;
import it.orionstudios.hooks.holograms.DecentHologramsHook;
import it.orionstudios.hooks.holograms.FancyHologramsHook;
import it.orionstudios.hooks.holograms.HologramHook;
import it.orionstudios.listeners.*;
import it.orionstudios.listeners.ActionBarListener;
import it.orionstudios.listeners.ChatTranslator;
import it.orionstudios.listeners.PacketListener;
import it.orionstudios.placeholders.MultiPlanetExpansion;
import it.orionstudios.translations.TranslationEngine;
import it.orionstudios.translations.cache.TranslationCache;
import it.orionstudios.translations.providers.*;
import it.orionstudios.listeners.PluginNameProtectorListener;
import it.orionstudios.utils.HttpClients;
import it.orionstudios.utils.MpError;
import it.orionstudios.utils.PluginNameProtector;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import java.io.*;
import java.net.URLClassLoader;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import org.bstats.bukkit.Metrics;

public class MultiPlanet extends JavaPlugin {

    private static MultiPlanet instance;
    private TranslationEngine translationEngine;
    private LanguageRegistry languages;
    private DatabaseManager dbManager;
    private TranslationCache translationCache;
    private FileConfiguration messagesConfig;
    public boolean debug;
    private HologramManager hologramManager;
    private final List<HologramHook> registeredHooks = new ArrayList<>();
    private final List<Map<String, String>> logBuffer = Collections.synchronizedList(new ArrayList<>());
    private LanguageCommand languageCommand;
    private GuiListener guiListener;
    private it.orionstudios.extensions.internal.ExtensionManager extensionManager;
    private URLClassLoader libraryClassLoader;
    private boolean shuttingDown = false;
    private TitlesListener titlesListener;
    private ActionBarListener actionBarListener;
    private PacketListener packetListener;
    private Metrics metrics;
    @Override
    public void onEnable() {
        instance = this;
        shuttingDown = false;
        saveDefaultConfig();
        debug = getConfig().getBoolean("debug", false);
        createMessagesConfig();
        metrics = new Metrics(this, 31942);
        try {
            languages = new LanguageRegistry(this);
            dbManager = new DatabaseManager(this);
            translationCache = new TranslationCache(this);
            translationCache.start()
                    .orTimeout(30, TimeUnit.SECONDS)
                    .whenComplete((ignored, error) -> {
                        if (error != null) {
                            MpError.CCH_ERR.warn(getLogger(), "the persistent cache backend did not start, "
                                    + "translations stay in memory for this session: " + error.getMessage());
                        } else {
                            getLogger().info("Translation cache ready (backend: " + translationCache.backendName() + ")");
                        }
                    });
            translationEngine = new TranslationEngine(this, translationCache);
            registerProviders();
            PluginNameProtector.refreshPluginNames();
            Bukkit.getPluginManager().registerEvents(
                    new PluginNameProtectorListener(), this
            );

            languageCommand = new LanguageCommand(this, translationCache);
            if (getCommand("language") != null) {
                getCommand("language").setExecutor(languageCommand);
                getCommand("language").setTabCompleter(languageCommand);
            } else {
                MpError.INTERNAL_ERROR.warn(getLogger(), "the \"language\" command is missing from plugin.yml");
            }


            LanguageGui languageGui = new LanguageGui(this, dbManager);
            getServer().getPluginManager().registerEvents(languageGui, this);
            getServer().getPluginManager().registerEvents(new LangDetector(this, dbManager, languageGui), this);

            getServer().getPluginManager().registerEvents(new ConfirmGuiListener(this), this);
            getServer().getPluginManager().registerEvents(new ChatTranslator(this, dbManager), this);

            if (getServer().getPluginManager().isPluginEnabled("TAB")) {
                it.orionstudios.hooks.tab.TabTranslator tabTranslator =
                        new it.orionstudios.hooks.tab.TabTranslator(this, dbManager);
                tabTranslator.registerExtension();
            }

            if (getServer().getPluginManager().isPluginEnabled("packetevents")) {
                titlesListener = new TitlesListener(this);
                actionBarListener = new ActionBarListener(this);

                guiListener = new GuiListener(this);
                getServer().getPluginManager().registerEvents(guiListener, this);

                packetListener = new PacketListener(this, dbManager);
                packetListener.register();
            } else {
                MpError.DPN_MSN.warn(getLogger(), "PacketEvents is not enabled: chat, title, GUI and hologram packet translations are disabled");
            }

            if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                new MultiPlanetExpansion(this, dbManager).register();
            } else {
                MpError.DPN_MSN.warn(getLogger(), "PlaceholderAPI is not enabled: MultiPlanet placeholders are unavailable");
            }

            if (getServer().getPluginManager().isPluginEnabled("DecentHolograms")) {
                hologramManager = eu.decentsoftware.holograms.api.DecentHologramsAPI.get().getHologramManager();
            }

            Bukkit.getScheduler().runTask(this, () -> {
                setupHooks();
                getEnabledMessage();
            });

            Bukkit.getScheduler().runTaskTimer(this, () -> {
                if (shuttingDown || registeredHooks.isEmpty()) return;
                if (!getConfig().getBoolean("translation.holograms-auto-patch", false)) return;

                for (HologramHook hook : new ArrayList<>(registeredHooks)) {
                    try {
                        if (hook instanceof DecentHologramsHook dh) {
                            dh.patchAllHolograms();
                        } else if (hook instanceof FancyHologramsHook fh) {
                            fh.patchAllHolograms();
                        }
                    } catch (Exception e) {
                        MpError.HLO_ERR_UPDATE.warn(getLogger(), "hologram auto patch failed for "
                                + hook.getPluginName(), e);
                    }
                }
            }, 200L, 200L);

            new it.orionstudios.utils.CheckUpdates(this).startCheck();
            loadExtensions();
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Critic Error while enabling MultiPlanet", e);
            getServer().getPluginManager().disablePlugin(this);
        }
    }


    @Override
    public void onDisable() {
        shuttingDown = true;
        if (extensionManager != null) extensionManager.shutdown();
        try {
            if (packetListener != null) {
                packetListener.shutdown();
                packetListener = null;
            }

            if (titlesListener != null) {
                titlesListener.shutdown();
                titlesListener = null;
            }

            if (actionBarListener != null) {
                actionBarListener.shutdown();
                actionBarListener = null;
            }

            if (guiListener != null) {
                guiListener.shutdown();
                guiListener = null;
            }
        } catch (Exception e) {
            getLogger().log(Level.WARNING, "Error while closing PacketEvents Listener", e);
        }

        if (translationEngine != null) {
            try {
                translationEngine.shutdown();
            } catch (Exception e) {
                getLogger().log(Level.WARNING, "Error while closing TranslationEngine", e);
            }
        }

        if (translationCache != null) translationCache.close();

        HttpClients.shutdown();

        if (dbManager != null) {
            try {
                dbManager.closeConnection();
            } catch (Exception e) {
                getLogger().log(Level.WARNING, "Error while closing the database", e);
            }
        }

        registeredHooks.clear();
        instance = null;
        getLogger().info("MultiPlanet disabled");
    }

    private void registerProviders() {
        if (translationEngine == null) return;
        translationEngine.registerProvider(new GoogleFreeTranslateProvider());
        translationEngine.registerProvider(new MyMemoryProvider());
        translationEngine.registerProvider(new GoogleTranslateProvider());
    }

    public static MultiPlanet getInstance() {
        return instance;
    }

    public LanguageRegistry getLanguages() {
        return languages;
    }

    public TranslationEngine getTranslationEngine() {
        return translationEngine;
    }

    public TranslationCache getCache() {
        return translationCache;
    }

    public DatabaseManager getDatabaseManager() {
        return dbManager;
    }

    public ExtensionManager getExtensionManager() {
        return extensionManager;
    }

    private void loadExtensions() {
        this.extensionManager = new it.orionstudios.extensions.internal.ExtensionManager(this);
        this.extensionManager.loadAll();
    }

    public void logDebug(String message, String type) {
        if (!debug) return;
        getLogger().info("[" + type + "] " + message);
    }

    public void reloadPlugin() {
        reloadConfig();
        debug = getConfig().getBoolean("debug", false);
        createMessagesConfig();

        if (languages != null) languages.reload();

        if (guiListener != null) guiListener.clearCache();

        if (translationEngine != null) {
            translationEngine.reloadCustomTranslations();
            translationEngine.warmUp();
        }

        getLogger().info("MultiPlanet reloaded");
    }

    private void getEnabledMessage() {
        String RESET = "\u001B[0m";
        String CYAN = "\u001B[36m";
        String PURPLE = "\u001B[35m";
        String BLUE = "\u001B[34m";
        String GREEN = "\u001B[32m";
        String GRAY = "\u001B[90m";

        System.out.println(CYAN + "  __  __       _ _   _ " + PURPLE + "  ____  _                  _ " + RESET);
        System.out.println(CYAN + " |  \\/  |_   _| | |_(_) " + PURPLE + "|  _ \\| | __ _ _ __   ___| |_" + RESET);
        System.out.println(CYAN + " | |\\/| | | | | | __| | " + PURPLE + "| |_) | |/ _` | '_ \\ / _ \\ __|" + RESET);
        System.out.println(CYAN + " | |  | | |_| | | |_| | " + PURPLE + "|  __/| | (_| | | | |  __/ |_" + RESET);
        System.out.println(CYAN + " |_|  |_|\\__,_|_|\\__|_|" + PURPLE + " |_|   |_|\\__,_|_| |_|\\___|\\__|" + RESET);
        System.out.println(GRAY + " ---------------------------------------------------------- " + RESET);
        System.out.println(GREEN + "  Status:    " + RESET + "Plugin successfully enabled!");
        System.out.println(GREEN + "  Version:   " + RESET + getPluginMeta().getVersion());
        System.out.println(BLUE + "  Author:    " + RESET + "DonalDuckyy");
        System.out.println(BLUE + "  Studio:    " + RESET + "OrionStudios");

        if (!registeredHooks.isEmpty()) {
            StringJoiner hooks = new StringJoiner(", ");
            for (HologramHook hook : registeredHooks) hooks.add(hook.getPluginName());
            System.out.println(BLUE + "  Hooks:     " + RESET + hooks);
        }

        System.out.println(GRAY + " ---------------------------------------------------------- " + RESET);
    }

    private void createMessagesConfig() {
        File file = new File(getDataFolder(), "messages.yml");
        if (!file.exists()) {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            saveResource("messages.yml", false);
        }
        messagesConfig = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
    }

    public static String colorize(String message) {
        if (message == null || message.isEmpty()) return "";

        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("&#[a-fA-F0-9]{6}");
        java.util.regex.Matcher matcher = pattern.matcher(message);

        while (matcher.find()) {
            String color = message.substring(matcher.start() + 1, matcher.end());
            message = message.replace("&" + color, net.md_5.bungee.api.ChatColor.of(color).toString());
            matcher = pattern.matcher(message);
        }

        return net.md_5.bungee.api.ChatColor.translateAlternateColorCodes('&', message);
    }

    public String getMessage(String path) {
        String message = messagesConfig.getString(path);
        return message == null ? "§cMissing path: " + path : colorize(message);
    }

    private void setupHooks() {
        registeredHooks.clear();

        if (getServer().getPluginManager().isPluginEnabled("DecentHolograms") && hologramManager != null) {
            try {
                DecentHologramsHook dh = new DecentHologramsHook(this, hologramManager);
                if (dh.isAvailable()) registeredHooks.add(dh);
            } catch (Exception e) {
                MpError.HLO_ERR_START.warn(getLogger(), "hologram hook failed to start", e);
            }
        }

        if (getServer().getPluginManager().isPluginEnabled("FancyHolograms")) {
            try {
                FancyHologramsHook fh = new FancyHologramsHook(this);
                if (fh.isAvailable()) registeredHooks.add(fh);
            } catch (Exception e) {
                MpError.HLO_ERR_START.warn(getLogger(), "hologram hook failed to start", e);
            }
        }
    }
}
