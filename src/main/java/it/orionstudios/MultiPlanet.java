
package it.orionstudios;

import com.comphenix.protocol.ProtocolLibrary;
import com.google.gson.Gson;
import eu.decentsoftware.holograms.api.holograms.HologramManager;
import it.orionstudios.analytics.AnalyticsManager;
import it.orionstudios.commands.LanguageCommand;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.guis.LanguageGui;
import it.orionstudios.hooks.holograms.DecentHologramsHook;
import it.orionstudios.hooks.holograms.FancyHologramsHook;
import it.orionstudios.hooks.holograms.HologramHook;
import it.orionstudios.hooks.holograms.UniversalPacketHologramHook;
import it.orionstudios.listeners.ChatTranslator;
import it.orionstudios.listeners.GuiListener;
import it.orionstudios.listeners.LangDetector;
import it.orionstudios.packets.PacketListener;
import it.orionstudios.placeholders.MultiPlanetExpansion;
import it.orionstudios.translations.TranslationEngine;
import it.orionstudios.translations.TranslationManager;
import it.orionstudios.translations.providers.*;
import okhttp3.*;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;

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
    private final OkHttpClient httpClient = new OkHttpClient();
    private final List<Map<String, String>> logBuffer = Collections.synchronizedList(new ArrayList<>());
    private String activeVipKey = "NOT_SET";
    private LanguageCommand languageCommand;
    private GuiListener guiListener;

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
        UniversalPacketHologramHook universalHook = new UniversalPacketHologramHook(this, this.getDatabaseManager());
        this.languageCommand = new LanguageCommand(this);
        getCommand("language").setExecutor(this.languageCommand);
        getCommand("language").setTabCompleter(this.languageCommand);
        getServer().getPluginManager().registerEvents(new LanguageGui(this, dbManager), this);
        getServer().getPluginManager().registerEvents(new LangDetector(this, dbManager, new LanguageGui(this, dbManager)), this);
        getServer().getPluginManager().registerEvents(new GuiListener(this), this);
        getServer().getPluginManager().registerEvents(new ChatTranslator(this, translationManager, dbManager), this);
        if (universalHook.isAvailable()) {
            universalHook.patchHolograms(null);
            this.getLogger().info("UniversalPacketHologramHook registrato e attivo per tutti i plugin esterni!");
        }
        getServer().getScheduler().runTaskTimer(this, () -> {
            for (Player onlinePlayer : Bukkit.getOnlinePlayers()) {
                for (HologramHook hook : registeredHooks) {
                    if (onlinePlayer != null && onlinePlayer.isOnline()) {
                        hook.patchHolograms(onlinePlayer);
                    }
                }
            }
        }, 100L, 100L);
        if (getServer().getPluginManager().isPluginEnabled("TAB")) {
            it.orionstudios.hooks.tab.TabTranslator tabTranslator = new it.orionstudios.hooks.tab.TabTranslator(this, dbManager);
            tabTranslator.registerExtension();
        } else {
            getLogger().warning("Plugin TAB non trovato. L'integrazione delle traduzioni per la Tablist non sarà attiva.");
        }
        getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            if (translationEngine != null) {
                translationEngine.getCacheL3().persist();
                logDebug("CACHE-L3: Saving...", "DEBUG");
            }
        }, 20 * 60 * 30L, 20 * 60 * 30L);

        registerProviders();

        this.analyticsManager = new AnalyticsManager();
        new PacketListener(this, dbManager).register();
        new MultiPlanetExpansion(this, translationManager, dbManager).register();
        this.debug = getConfig().getBoolean("debug", true);

        warmup();
        loadLicense();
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
        this.translationEngine.registerProvider(new MyMemoryProvider());
        this.translationEngine.registerProvider(new GoogleTranslateProvider());
        this.translationEngine.registerProvider(new LibreTranslateProvider());
        this.translationEngine.registerProvider(new LibreTranslateFreeProvider());
        this.translationEngine.registerProvider(new CustomTranslationProvider());
        //this.translationEngine.registerProvider(new OrionCloudProvider());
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

    public void logDebug(String msg, String type) {
        if (!debug) return;

        getLogger().info("[" + type + "] " + msg);

        Map<String, String> logEntry = new HashMap<>();
        logEntry.put("message", msg);
        logEntry.put("type", type);
        logEntry.put("timestamp", java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")));

        String json = new Gson().toJson(Collections.singletonList(logEntry));

        RequestBody body = RequestBody.create(json, MediaType.get("application/json; charset=utf-8"));
        Request request = new Request.Builder()
                .url("http://api.orionstudios.it:3000/api/debug")
                .header("x-vip-key", "v189y5u60j")
                .post(body)
                .build();

        httpClient.newCall(request).enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException e) {}
            @Override public void onResponse(Call call, Response response) throws IOException {
                response.close();
            }
        });
    }
    public void reloadPlugin() {
        reloadConfig();
        if (this.guiListener != null) {
            this.guiListener.clearCache();
        }
        createMessagesConfig();
        this.debug = getConfig().getBoolean("debug", true);
        if (this.translationEngine != null) {
        } else {
            this.translationEngine = new TranslationEngine(this);
        }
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
        System.out.println(GREEN + "  Version:   " + RESET + "0.2.0");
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
            System.out.println(BLUE + "  Hooks:     " + RESET + hooksList);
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
    public void loadLicense() {
        File file = new File(getDataFolder(), ".license.dat");
        if (file.exists()) {
            try {
                String content = Files.readString(file.toPath());
                this.activeVipKey = new String(Base64.getDecoder().decode(content));
                getLogger().info("Licenza caricata correttamente.");
            } catch (Exception e) {
                getLogger().warning("Impossibile leggere il file di licenza.");
            }
        }
    }

    public String getVipKey() {
        return activeVipKey;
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
