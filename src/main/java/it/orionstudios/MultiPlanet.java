
package it.orionstudios;

import com.comphenix.protocol.ProtocolLibrary;
import eu.decentsoftware.holograms.api.holograms.HologramManager;
import it.orionstudios.analytics.AnalyticsManager;
import it.orionstudios.commands.LanguageCommand;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.guis.LanguageGui;
import it.orionstudios.hooks.holograms.DecentHologramsHook;
import it.orionstudios.hooks.holograms.FancyHologramsHook;
import it.orionstudios.hooks.holograms.HologramHook;
import it.orionstudios.listeners.ChatTranslator;
import it.orionstudios.listeners.GuiListener;
import it.orionstudios.listeners.LangDetector;
import it.orionstudios.packets.PacketListener;
import it.orionstudios.placeholders.MultiPlanetExpansion;
import it.orionstudios.translations.TranslationEngine;
import it.orionstudios.translations.TranslationManager;
import it.orionstudios.translations.providers.*;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class MultiPlanet extends JavaPlugin {

    private static MultiPlanet instance;
    private TranslationEngine translationEngine;
    private TranslationManager translationManager;
    private DatabaseManager dbManager;
    private FileConfiguration messagesConfig;
    public boolean debug;
    private HologramManager hologramManager;
    private AnalyticsManager analyticsManager;
    private final List<HologramHook> registeredHooks = new ArrayList<>();

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        createMessagesConfig();
        this.dbManager = new DatabaseManager(this);
        this.translationEngine = new TranslationEngine(this);
        if (getServer().getPluginManager().isPluginEnabled("DecentHolograms")) {
            this.hologramManager = eu.decentsoftware.holograms.api.DecentHologramsAPI.get().getHologramManager();
        }
        this.translationManager = new TranslationManager(this, dbManager);
        setupHooks();
        getServer().getPluginManager().registerEvents(new LanguageGui(this,dbManager), this);
        getServer().getPluginManager().registerEvents(new LangDetector(this, dbManager, new LanguageGui(this, dbManager)), this);
        getServer().getPluginManager().registerEvents(new ChatTranslator(this, translationManager, dbManager), this);
        //getServer().getPluginManager().registerEvents(new GuiListener(this), this);
        getServer().getScheduler().runTaskTimer(this, () -> {
            for (HologramHook hook : registeredHooks) {
                hook.patchHolograms(null);
            }
        }, 100L, 100L);
        getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            if (translationEngine != null) {
                translationEngine.getCacheL3().persist();
                logDebug("CACHE-L3: Salvataggio automatico periodico eseguito.");
            }
        }, 20 * 60 * 30L, 20 * 60 * 30L);
        registerProviders();
        getCommand("language").setExecutor(new LanguageCommand(this));
        getCommand("language").setTabCompleter(new LanguageCommand(this));
        this.analyticsManager = new AnalyticsManager();
        new PacketListener(this, dbManager).register();
        new MultiPlanetExpansion(this, translationManager, dbManager).register();
        this.debug = getConfig().getBoolean("debug", true);
        warmup();
        getEnabledMessage();
    }

    private void warmup() {
        List<String> commonPhrases = Arrays.asList(
                "joined the game",
                "left the game",
                "Welcome to the server!",
                "staff is now online"
        );
        List<String> mainLangs = Arrays.asList("it", "en", "es");

        translationEngine.warmup(commonPhrases, mainLangs);
    }

    @Override
    public void onDisable() {
        if (this.dbManager != null) {
            this.dbManager.closeConnection();
        }
        if (getServer().getPluginManager().getPlugin("ProtocolLib") != null) {
            ProtocolLibrary.getProtocolManager().removePacketListeners(this);
            ProtocolLibrary.getProtocolManager().getAsynchronousManager().unregisterAsyncHandlers(this);
        }
        if (this.translationEngine != null) {
            this.translationEngine.shutdown();
        }
    }

    private void registerProviders() {
        this.translationEngine.registerProvider(new GoogleFreeTranslateProvider());
        //this.translationEngine.registerProvider(new MyMemoryProvider());
        this.translationEngine.registerProvider(new GoogleTranslateProvider());
        this.translationEngine.registerProvider(new LibreTranslateProvider());
        this.translationEngine.registerProvider(new LibreTranslateFreeProvider());
        this.translationEngine.registerProvider(new CustomTranslationProvider());
    }

    public static MultiPlanet getInstance() {
        return instance;
    }

    public TranslationEngine getTranslationEngine() {
        return translationEngine;
    }

    public DatabaseManager getDatabaseManager() {
        return dbManager;
    }

    public AnalyticsManager getAnalyticsManager() {
        return analyticsManager;
    }

    public void logDebug(String msg) {
        if (debug) {
            getLogger().info("[DEBUG] " + msg);
        }
    }
    public void reloadPlugin() {
        reloadConfig();
        createMessagesConfig();
        this.debug = getConfig().getBoolean("debug", true);
        this.translationEngine = new TranslationEngine(this);
        registerProviders();
    }
    private void getEnabledMessage() {
        String RESET  = "\u001B[0m";
        String CYAN   = "\u001B[36m";
        String PURPLE = "\u001B[35m";
        String BLUE   = "\u001B[34m";
        String GREEN  = "\u001B[32m";
        String GRAY   = "\u001B[90m";
        System.out.println(CYAN + "  __  __       _ _   _ " + PURPLE + "  ____  _                  _ " + RESET);
        System.out.println(CYAN + " |  \\/  |_   _| | |_(_) " + PURPLE + "|  _ \\| | __ _ _ __   ___| |_" + RESET);
        System.out.println(CYAN + " | |\\/| | | | | | __| | " + PURPLE + "| |_) | |/ _` | '_ \\ / _ \\ __|" + RESET);
        System.out.println(CYAN + " | |  | | |_| | | |_| | " + PURPLE + "|  __/| | (_| | | | |  __/ |_" + RESET);
        System.out.println(CYAN + " |_|  |_|\\__,_|_|\\__|_|" + PURPLE + " |_|   |_|\\__,_|_| |_|\\___|\\__|" + RESET);
        System.out.println(GRAY + " ---------------------------------------------------------- " + RESET);
        System.out.println(GREEN + "  Status:    " + RESET + "Plugin successfully enabled!");
        System.out.println(GREEN + "  Version:   " + RESET + "0.0.8");
        System.out.println(BLUE  + "  Author:    " + RESET + "DonalDuckyy");
        System.out.println(BLUE  + "  Studio:    " + RESET + "OrionStudios");
        if (!registeredHooks.isEmpty()) {
            StringBuilder hooksList = new StringBuilder();
            for (int i = 0; i < registeredHooks.size(); i++) {
                hooksList.append(registeredHooks.get(i).getPluginName());
                if (i < registeredHooks.size() - 1) {
                    hooksList.append(", ");
                }
            }
            System.out.println(BLUE + "  Hooks:     " + RESET + hooksList.toString());
        }
        System.out.println(GRAY + " ---------------------------------------------------------- " + RESET);
    }
    private void createMessagesConfig() {
        java.io.File messagesConfigFile = new java.io.File(getDataFolder(), "messages.yml");
        if (!messagesConfigFile.exists()) {
            messagesConfigFile.getParentFile().mkdirs();
            saveResource("messages.yml", false);
        }
        messagesConfig = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(messagesConfigFile);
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
        String msg = messagesConfig.getString(path);
        if (msg == null) return "§cMissing path: " + path;
        return colorize(msg);
    }
    private void setupHooks() {
        DecentHologramsHook dh = new DecentHologramsHook(this, hologramManager);
        if (dh.isAvailable()) {
            registeredHooks.add(dh);
        }

        FancyHologramsHook fh = new FancyHologramsHook(this);
        if (fh.isAvailable()) {
            registeredHooks.add(fh);
        }
    }
    public void updateAllHolograms(Player player) {
        for (HologramHook hook : registeredHooks) {
            hook.patchHolograms(player);
        }
    }
}
