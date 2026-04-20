
package it.orionstudios;

import it.orionstudios.commands.ReloadCommand;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.guis.LanguageGUI;
import it.orionstudios.listeners.ChatTranslator;
import it.orionstudios.packets.PacketListener;
import it.orionstudios.placeholders.MultiPlanetExpansion;
import it.orionstudios.translations.TranslationEngine;
import it.orionstudios.translations.TranslationManager;
import it.orionstudios.translations.providers.*;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public class MultiPlanet extends JavaPlugin {

    private static MultiPlanet instance;
    private TranslationEngine translationEngine;
    private TranslationManager translationManager;
    private DatabaseManager dbManager;
    private FileConfiguration messagesConfig;
    public boolean debug;

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        createMessagesConfig();
        this.dbManager = new DatabaseManager(this);
        this.translationEngine = new TranslationEngine(this);
        this.translationManager = new TranslationManager(this, dbManager);

        getServer().getPluginManager().registerEvents(new LanguageGUI(this,dbManager), this);
        getServer().getPluginManager().registerEvents(new ChatTranslator(this, translationManager, dbManager), this);
        registerProviders();

        getCommand("language").setExecutor((sender, cmd, label, args) -> {
            if (sender instanceof org.bukkit.entity.Player p) {
                new LanguageGUI(this, dbManager).open(p);
            }
            return true;
        });
        getCommand("langreload").setExecutor(new ReloadCommand(this));
        new PacketListener(this, dbManager, translationManager).register();
        new MultiPlanetExpansion(this, translationManager, dbManager).register();
        this.debug = getConfig().getBoolean("debug", true);
        getEnabledMessage();
    }

    @Override
    public void onDisable() {
        if (this.dbManager != null) {
            this.dbManager.closeConnection();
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
        System.out.println(GREEN + "  Version:   " + RESET + "0.0.3");
        System.out.println(BLUE  + "  Author:    " + RESET + "DonalDuckyy");
        System.out.println(BLUE  + "  Studio:    " + RESET + "Founder @ OrionStudios");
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
        // Supporto per HEX colors (&#FFFFFF)
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("&#[a-fA-F0-9]{6}");
        java.util.regex.Matcher matcher = pattern.matcher(message);

        while (matcher.find()) {
            String color = message.substring(matcher.start() + 1, matcher.end());
            message = message.replace("&" + color, net.md_5.bungee.api.ChatColor.of(color).toString());
            matcher = pattern.matcher(message);
        }
        // Supporto per colori classici (&a, &b, ecc.)
        return net.md_5.bungee.api.ChatColor.translateAlternateColorCodes('&', message);
    }
    public String getMessage(String path) {
        String msg = messagesConfig.getString(path);
        if (msg == null) return "§cMissing path: " + path;
        return colorize(msg);
    }
}
