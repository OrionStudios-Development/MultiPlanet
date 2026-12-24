package it.orionstudios.commands;

import eu.decentsoftware.holograms.api.DecentHologramsAPI;
import it.orionstudios.utils.MpError;
import it.orionstudios.MultiPlanet;
import it.orionstudios.extensions.internal.ExtensionManager;
import it.orionstudios.guis.ConfirmGui;
import it.orionstudios.guis.LanguageGui;
import it.orionstudios.hooks.holograms.DecentHologramsHook;
import it.orionstudios.hooks.holograms.FancyHologramsHook;
import it.orionstudios.translations.cache.TranslationCache;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.util.StringUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import it.orionstudios.utils.ColorFormatter;

public class LanguageCommand implements CommandExecutor, TabCompleter {

    private final MultiPlanet plugin;
    private ExtensionManager manager;
    private static final Pattern VARIABLE_PATTERN = Pattern.compile("(%[^%]+%|&[0-9a-fk-orx]|&#[0-9a-f]{6}|<[^>]+>)");
    private static final Pattern COLOR_AND_VAR_PATTERN = Pattern.compile(
            "(%[^%]+%)|" +
                    "(&?#[A-Fa-f0-9]{6})|" +
                    "([&§][0-9a-fA-Fk-orK-OR])|" +
                    "(<[^>]+>)"
    );
    private final Map<String, Long> pendingConfirmations = new ConcurrentHashMap<>();
    private static final long CONFIRM_TIMEOUT_MS = 30_000;
    private static final Pattern MP_WRAP_PAT_CMD = Pattern.compile("(?i)%multiplanet_(?:translate|tabtranslate)_(.*?)%");
    private List<String> cachedHologramNames = Collections.emptyList();
    private long hologramNamesCacheExpiry = 0L;
    private static final long HOLOGRAM_CACHE_TTL = 5000L;
    public LanguageCommand(MultiPlanet plugin, TranslationCache translationCache) {
        this.plugin = plugin;
    }

    private String confirmKey(CommandSender sender, String action) {
        String who = (sender instanceof Player p) ? p.getUniqueId().toString() : "CONSOLE";
        return who + "|" + action;
    }

    private boolean confirmOrWarn(CommandSender sender, String action, String targetLabel) {
        String key = confirmKey(sender, action);
        Long ts = pendingConfirmations.get(key);
        long now = System.currentTimeMillis();
        if (ts != null && (now - ts) <= CONFIRM_TIMEOUT_MS) {
            pendingConfirmations.remove(key);
            return true;
        }
        pendingConfirmations.put(key, now);
        ArrayList<String> messages = new ArrayList<>(
                plugin.getConfig().getStringList("admin.confirmation.warning")
        );
        String prefix = plugin.getMessage("general.prefix");
        for (String message : messages) {
            sender.sendMessage(prefix + message.replace("%target%", targetLabel));
        }
        return false;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        String prefix = plugin.getMessage("general.prefix");

        if (args.length > 0) {
            String sub = args[0].toLowerCase();

            if (sub.equals("admin")) {
                if (!sender.hasPermission("multiplanet.admin")) {
                    sender.sendMessage(prefix + plugin.getMessage("general.no-permission"));
                    return true;
                }
                processAdminCommand(sender, args);
                return true;
            }
            if (sender instanceof Player player && plugin.getLanguages().isSupported(sub)) {
                new ConfirmGui(plugin, sub).open(player);
                return true;
            }
        }

        if (sender instanceof Player player) {
            new LanguageGui(plugin, plugin.getDatabaseManager()).open(player);
        }
        return true;
    }
    private void processExtensionsCommand(CommandSender sender, String[] args) {
        String prefix = plugin.getMessage("general.prefix");
        ExtensionManager manager = plugin.getExtensionManager();

        if (manager == null) {
            plugin.getMessage("admin.not-initialized");
            return;
        }

        if (args.length < 3) {
            sendExtensionsHelp(sender);
            return;
        }

        String action = args[2].toLowerCase(Locale.ROOT);

        switch (action) {
            case "help" -> sendExtensionsHelp(sender);

            case "scan" -> {
                int count = manager.scanExtensions();

                plugin.getMessage("admin.scan-completed").replace("%count%", Integer.toString(count));
            }

            case "loadall" -> {
                manager.loadAll();

                int enabled = 0;
                for (ExtensionManager.ExtensionInfo info : manager.getExtensionInfos()) {
                    if (info.enabled()) enabled++;
                }
                int total = manager.getExtensionInfos().size();
                plugin.getMessage("admin.scan-completed").replace("%enabled%", Integer.toString(enabled).replace("%total%", Integer.toString(total)));
            }

            case "list" -> {
                List<ExtensionManager.ExtensionInfo> extensions =
                        manager.getExtensionInfos();

                plugin.getMessage("admin.list-header");

                if (extensions.isEmpty()) {
                    plugin.getMessage("admin.none-installed");
                    return;
                }

                for (ExtensionManager.ExtensionInfo extension : extensions) {
                    String status = extension.enabled()
                            ? "§aENABLED"
                            : extension.failed()
                            ? "§cFAILED"
                            : "§cDISABLED";

                    sender.sendMessage(
                            prefix + "§b" + extension.id()
                                    + " §7- §f" + extension.name()
                                    + " §7(v" + extension.version() + ") "
                                    + status
                    );
                }
            }

            case "info" -> {
                if (args.length < 4) {
                    sender.sendMessage(prefix + plugin.getMessage("extensions.info.usage"));
                    return;
                }

                ExtensionManager.ExtensionInfo extension = manager.getExtensionInfo(args[3]);

                if (extension == null) {
                    sender.sendMessage(prefix + plugin.getMessage("extensions.info.not-found")
                            .replace("%id%", args[3]));
                    return;
                }

                String status = extension.enabled()
                        ? plugin.getMessage("extensions.info.status-enabled")
                        : extension.failed()
                        ? plugin.getMessage("extensions.info.status-failed")
                        : plugin.getMessage("extensions.info.status-disabled");

                String dependencies = extension.dependencies().isEmpty()
                        ? plugin.getMessage("extensions.info.no-dependencies")
                        : String.join(", ", extension.dependencies());

                sender.sendMessage(prefix + plugin.getMessage("extensions.info.header"));

                ArrayList<String> messages = new ArrayList<>(
                        plugin.getConfig().getStringList("extensions.info.lines")
                );

                for (String message : messages) {
                    sender.sendMessage(prefix + message
                            .replace("%id%", extension.id())
                            .replace("%name%", extension.name())
                            .replace("%version%", extension.version())
                            .replace("%api%", extension.apiVersion())
                            .replace("%main%", extension.main())
                            .replace("%dependencies%", dependencies)
                            .replace("%status%", status));
                }
            }

            case "load" -> {
                if (args.length < 4) {
                    sender.sendMessage(prefix + plugin.getMessage("extensions.usage.load"));
                    return;
                }

                String id = args[3];

                if (manager.enableExtension(id)) {
                    sender.sendMessage(prefix + plugin.getMessage("extensions.loaded")
                            .replace("%id%", id));
                } else {
                    sender.sendMessage(prefix + plugin.getMessage("extensions.load-failed")
                            .replace("%id%", id));
                }
            }

            case "unload" -> {
                if (args.length < 4) {
                    sender.sendMessage(prefix + plugin.getMessage("extensions.usage.unload"));
                    return;
                }

                String id = args[3];

                if (manager.disableExtension(id)) {
                    sender.sendMessage(prefix + plugin.getMessage("extensions.unloaded")
                            .replace("%id%", id));
                } else {
                    sender.sendMessage(prefix + plugin.getMessage("extensions.unload-failed")
                            .replace("%id%", id));
                }
            }

            case "reload" -> {
                if (args.length < 4) {
                    sender.sendMessage(prefix + plugin.getMessage("extensions.usage.reload"));
                    return;
                }

                String id = args[3];

                if (manager.reloadExtension(id)) {
                    sender.sendMessage(prefix + plugin.getMessage("extensions.reloaded")
                            .replace("%id%", id));
                } else {
                    sender.sendMessage(prefix + plugin.getMessage("extensions.reload-failed")
                            .replace("%id%", id));
                }
            }

            default -> sendExtensionsHelp(sender);
        }
    }

    private void sendExtensionsHelp(CommandSender sender) {
        String prefix = plugin.getMessage("general.prefix");

        ArrayList<String> messages = new ArrayList<>(
                plugin.getConfig().getStringList("extensions.help")
        );

        for (String message : messages) {
            sender.sendMessage(prefix + message);
        }
    }
    private void processAdminCommand(CommandSender sender, String[] args) {
        String prefix = plugin.getMessage("general.prefix");
        if (args.length < 2) {
            sendAdminHelp(sender);
            return;
        }

        String action = args[1].toLowerCase();

        if (action.equals("extensions")) {
            processExtensionsCommand(sender, args);
            return;
        }

        if (action.equals("holograms") || action.equals("chat") || action.equals("guis") || action.equals("tab")) {
            if (action.equals("tab") && args.length >= 3 && args[2].equalsIgnoreCase("translate")) {
                if (!confirmOrWarn(sender, "tab_translate", "TAB e Scoreboard")) return;
                processTabAutoTranslation(sender, action);
                return;
            }
            if (action.equals("holograms") && args.length >= 3 && args[2].equalsIgnoreCase("translate")) {
                processHologramsTranslate(sender, args);
                return;
            }
            processToggleCommand(sender, args);
            return;
        }

        if (action.equals("cache")) {
            processCacheCommand(sender, Arrays.copyOfRange(args, 1, args.length));
            return;
        }
        if (action.equals("reload")) {
            performReload(sender);
            return;
        }

        switch (action) {
            case "restore":
                processRestoreCommand(sender, args);
                break;

            case "bypasswords":
                if (args.length < 4) {
                    sender.sendMessage(prefix + plugin.getMessage("admin.usage-bypasswords"));
                    return;
                }
                String mode = args[2].toLowerCase();
                String word = args[3];

                List<String> bypassWords = new ArrayList<>(plugin.getConfig().getStringList("bypass_words"));

                if (mode.equals("add")) {
                    if (bypassWords.contains(word)) {
                        sender.sendMessage(prefix + plugin.getMessage("admin.bypass-already-exists").replace("%word%", word));
                        return;
                    }
                    bypassWords.add(word);
                    plugin.getConfig().set("bypass_words", bypassWords);
                    plugin.saveConfig();
                    sender.sendMessage(prefix + plugin.getMessage("admin.bypass-added").replace("%word%", word));
                } else if (mode.equals("remove")) {
                    if (word.equalsIgnoreCase("all")) {
                        bypassWords.clear();
                        plugin.getConfig().set("bypass_words", bypassWords);
                        plugin.saveConfig();
                        sender.sendMessage(prefix + plugin.getMessage("admin.bypass-removed-all"));
                    } else {
                        if (!bypassWords.contains(word)) {
                            sender.sendMessage(prefix + plugin.getMessage("admin.bypass-not-found").replace("%word%", word));
                            return;
                        }
                        bypassWords.remove(word);
                        plugin.getConfig().set("bypass_words", bypassWords);
                        plugin.saveConfig();
                        sender.sendMessage(prefix + plugin.getMessage("admin.bypass-removed").replace("%word%", word));
                    }
                }
                break;

            case "translator":
                if (args.length < 3) {
                    sender.sendMessage(prefix + plugin.getMessage("admin.usage-translator"));
                    return;
                }
                String newTranslator = args[2].toLowerCase();
                List<String> validTranslators = providerNames();
                if (!validTranslators.contains(newTranslator)) {
                    sender.sendMessage(prefix + plugin.getMessage("admin.translator-invalid")
                            .replace("%providers%", String.join(", ", validTranslators)));
                    return;
                }
                // used to write translator.active-provider, a path the engine never reads
                plugin.getConfig().set("translation.active-provider", newTranslator);
                plugin.saveConfig();
                sender.sendMessage(prefix + plugin.getMessage("admin.translator-changed").replace("%translator%", newTranslator));
                break;

            case "player":
                if (args.length < 4) {
                    sendAdminHelp(sender);
                    return;
                }
                String targetName = args[2];
                String pSub = args[3].toLowerCase();

                if (pSub.equals("language") && args.length >= 6 && args[4].equalsIgnoreCase("set")) {
                    String targetLang = args[5].toLowerCase();
                    if (!plugin.getLanguages().isSupported(targetLang)) {
                        sender.sendMessage(prefix + plugin.getMessage("admin.player-lang-invalid")
                                .replace("%languages%", String.join(", ", plugin.getLanguages().codes())));
                        return;
                    }

                    plugin.getDatabaseManager().updatePlayerLanguageByName(targetName, targetLang);
                    sender.sendMessage(prefix + plugin.getMessage("admin.player-lang-set")
                            .replace("%player%", targetName)
                            .replace("%language%", targetLang.toUpperCase()));
                } else {
                    sendAdminHelp(sender);
                }
                break;

            default:
                sendAdminHelp(sender);
                break;
        }
    }

    private void processToggleCommand(CommandSender sender, String[] args) {
        String prefix = plugin.getMessage("general.prefix");
        String sub = args[1].toLowerCase();

        if (args.length < 3) {
            String extra = sub.equals("guis")
                    ? plugin.getMessage("admin.toggle.usage-guis")
                    : "";

            sender.sendMessage(prefix + plugin.getMessage("admin.toggle.usage")
                    .replace("%sub%", sub)
                    .replace("%extra%", extra));
            return;
        }

        if (sub.equals("guis")) {
            String secondary = args[2].toLowerCase();

            if (secondary.equals("inventory") || secondary.equals("hotbar") || secondary.equals("guis")) {
                if (args.length < 4) {
                    sender.sendMessage(prefix + plugin.getMessage("admin.toggle.missing-value")
                            .replace("%section%", secondary));
                    return;
                }

                String valStr = args[3].toLowerCase();

                if (!valStr.equals("true") && !valStr.equals("false")) {
                    sender.sendMessage(prefix + plugin.getMessage("admin.toggle.invalid-value"));
                    return;
                }

                boolean val = Boolean.parseBoolean(valStr);
                plugin.getConfig().set("translation.guis." + secondary, val);
                plugin.saveConfig();

                sender.sendMessage(prefix + plugin.getMessage("admin.toggle.saved")
                        .replace("%path%", "translation.guis." + secondary)
                        .replace("%value%", val ? "§a§lTRUE" : "§c§lFALSE"));
                return;
            }
        }

        String valueStr = args[2].toLowerCase();

        if (!valueStr.equals("true") && !valueStr.equals("false")) {
            sender.sendMessage(prefix + plugin.getMessage("admin.toggle.invalid-value"));
            return;
        }

        boolean value = Boolean.parseBoolean(valueStr);
        String path;

        switch (sub) {
            case "holograms":
                path = "translation.holograms";
                break;
            case "chat":
                path = "translation.chat";
                break;
            case "tab":
                path = "translation.tab_scoreboard";
                break;
            case "guis":
                path = "translation.guis.guis";
                break;
            default:
                return;
        }

        plugin.getConfig().set(path, value);
        plugin.saveConfig();

        sender.sendMessage(prefix + plugin.getMessage("admin.toggle.saved")
                .replace("%path%", path)
                .replace("%value%", value ? "§a§lTRUE" : "§c§lFALSE"));
    }

    private void processCacheCommand(CommandSender sender, String[] args) {
        String prefix = plugin.getMessage("general.prefix");
        if (args.length < 2) {
            sender.sendMessage(prefix + plugin.getMessage("cache.usage"));
            return;
        }
        TranslationCache cache = plugin.getCache();
        if (cache == null) {
            sender.sendMessage(prefix + plugin.getMessage("cache.not-initialized"));
            return;
        }
        String action = args[1].toLowerCase(java.util.Locale.ROOT);
        if (action.equals("clear")) {
            sender.sendMessage(prefix + plugin.getMessage("cache.clearing"));
            cache.clearCache().whenComplete((ignored, error) -> {
                org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                    if (error != null) {
                        sender.sendMessage(prefix + "§cCache clear failed: " + error.getMessage());
                        return;
                    }
                    sender.sendMessage(prefix + plugin.getMessage("cache.cleared"));
                    sender.sendMessage(prefix + plugin.getMessage("cache.backup-notice"));
                });
            });
        } else if (action.equals("recovery")) {
            sender.sendMessage(prefix + plugin.getMessage("cache.recovering"));
            cache.recoveryCache().whenComplete((restored, error) -> {
                org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                    if (error != null) sender.sendMessage(prefix + "§cCache recovery failed: " + error.getMessage());
                    else if (!restored) sender.sendMessage(prefix + "§eNo cache backup available.");
                    else sender.sendMessage(prefix + plugin.getMessage("cache.recovered"));
                });
            });
        } else {
            sender.sendMessage(prefix + plugin.getMessage("cache.unrecognized"));
        }
    }


    private void sendAdminHelp(CommandSender sender) {
        String prefix = plugin.getMessage("general.prefix");

        ArrayList<String> messages = new ArrayList<>(
                plugin.getConfig().getStringList("admin.help.lines")
        );

        for (String message : messages) {
            sender.sendMessage(prefix + message);
        }
    }

    private void processTabAutoTranslation(CommandSender sender, String type) {
        String prefix = plugin.getMessage("general.prefix");
        File tabFolder = new File(plugin.getDataFolder().getParentFile(), "TAB");
        if (!tabFolder.exists()) {
            sender.sendMessage(prefix + plugin.getMessage("tab-translation.folder-missing"));
            return;
        }

        File targetFile = type.equals("tab")
                ? new File(tabFolder, "config.yml")
                : new File(tabFolder, "scoreboard.yml");

        if (!targetFile.exists()) {
            sender.sendMessage(prefix + plugin.getMessage("tab-translation.file-missing").replace("%file%", targetFile.getName()));
            return;
        }

        sender.sendMessage(prefix + plugin.getMessage("tab-translation.reading").replace("%file%", targetFile.getName()));

        try {
            YamlConfiguration config = YamlConfiguration.loadConfiguration(targetFile);
            boolean modificato = false;

            if (type.equals("tab")) {
                if (config.contains("header-footer.designs")) {
                    org.bukkit.configuration.ConfigurationSection designs = config.getConfigurationSection("header-footer.designs");
                    for (String designName : designs.getKeys(false)) {
                        String basePath = "header-footer.designs." + designName;

                        if (config.isList(basePath + ".header")) {
                            List<String> header = config.getStringList(basePath + ".header");
                            if (processAndNormalizeList(header)) {
                                config.set(basePath + ".header", header);
                                modificato = true;
                            }
                        }
                        if (config.isList(basePath + ".footer")) {
                            List<String> footer = config.getStringList(basePath + ".footer");
                            if (processAndNormalizeList(footer)) {
                                config.set(basePath + ".footer", footer);
                                modificato = true;
                            }
                        }
                    }
                }

                if (config.contains("bossbar.bars")) {
                    org.bukkit.configuration.ConfigurationSection bars = config.getConfigurationSection("bossbar.bars");
                    for (String barName : bars.getKeys(false)) {
                        String textPath = "bossbar.bars." + barName + ".text";
                        if (config.isString(textPath)) {
                            String textValue = config.getString(textPath);
                            if (shouldTranslate(textValue)) {
                                config.set(textPath, convertSingleString(textValue));
                                modificato = true;
                            }
                        }
                    }
                }

                if (config.contains("layout.layouts")) {
                    org.bukkit.configuration.ConfigurationSection layouts = config.getConfigurationSection("layout.layouts");
                    for (String layoutName : layouts.getKeys(false)) {
                        String fixedSlotsPath = "layout.layouts." + layoutName + ".fixed-slots";
                        if (config.isList(fixedSlotsPath)) {
                            List<String> slots = config.getStringList(fixedSlotsPath);
                            if (processAndNormalizeList(slots)) {
                                config.set(fixedSlotsPath, slots);
                                modificato = true;
                            }
                        }
                    }
                }
            }

            if (config.contains("scoreboard.scoreboards") || config.contains("scoreboards")) {
                String root = config.contains("scoreboard.scoreboards") ? "scoreboard.scoreboards" : "scoreboards";
                org.bukkit.configuration.ConfigurationSection scoreboards = config.getConfigurationSection(root);

                for (String sbName : scoreboards.getKeys(false)) {
                    String basePath = root + "." + sbName;

                    String titlePath = basePath + ".title";
                    if (config.isString(titlePath)) {
                        String titleValue = config.getString(titlePath);
                        if (shouldTranslate(titleValue)) {
                            config.set(titlePath, convertSingleString(titleValue));
                            modificato = true;
                        }
                    }

                    String linesPath = basePath + ".lines";
                    if (config.isList(linesPath)) {
                        List<String> lines = config.getStringList(linesPath);
                        if (processAndNormalizeList(lines)) {
                            config.set(linesPath, lines);
                            modificato = true;
                        }
                    }
                }
            }

            if (modificato) {
                config.save(targetFile);
                sender.sendMessage(prefix + plugin.getMessage("tab-translation.completed").replace("%file%", targetFile.getName()));
                sender.sendMessage(prefix + plugin.getMessage("tab-translation.reload-notice"));
            } else {
                sender.sendMessage(prefix + plugin.getMessage("tab-translation.no-strings-found"));
            }

        } catch (IOException e) {
            sender.sendMessage(prefix + plugin.getMessage("tab-translation.save-error").replace("%error%", e.getMessage()));
        }
    }

    private void processHologramsTranslate(CommandSender sender, String[] args) {
        String prefix = plugin.getMessage("general.prefix");

        if (args.length < 4) {
            sender.sendMessage(prefix + plugin.getMessage("holograms.translate.usage"));
            return;
        }

        String target = args[3];
        String actionKey = "holograms_translate|" + target.toLowerCase();
        String label = target.equalsIgnoreCase("all")
                ? "ALL holograms"
                : "hologram '" + target + "'";

        if (!confirmOrWarn(sender, actionKey, label)) return;

        sender.sendMessage(prefix + plugin.getMessage("holograms.translate.translating"));

        int result = patchHolograms(target);

        if (result < 0) {
            sender.sendMessage(prefix + plugin.getMessage("holograms.translate.unsupported"));
        } else if (result == 0) {
            sender.sendMessage(prefix + plugin.getMessage("holograms.translate.not-found")
                    .replace("%target%", target));
        } else {
            ArrayList<String> messages = new ArrayList<>(
                    plugin.getConfig().getStringList("holograms.translate.completed")
            );

            for (String message : messages) {
                sender.sendMessage(prefix + message.replace("%count%", String.valueOf(result)));
            }
        }
    }

    private int patchHolograms(String target) {
        boolean anyPluginFound = false;
        int count = 0;

        if (Bukkit.getPluginManager().isPluginEnabled("DecentHolograms")) {
            anyPluginFound = true;
            try {
                eu.decentsoftware.holograms.api.holograms.HologramManager manager =
                        eu.decentsoftware.holograms.api.DecentHologramsAPI.get().getHologramManager();
                it.orionstudios.hooks.holograms.DecentHologramsHook hook =
                        new it.orionstudios.hooks.holograms.DecentHologramsHook(plugin, manager);
                if (target.equalsIgnoreCase("all")) {
                    hook.patchAllHologramsManual();
                    count += hook.listHologramNames().size();
                } else if (hook.patchHologram(target)) {
                    count++;
                }
            } catch (Throwable t) {
                plugin.logDebug(MpError.HLO_ERR_TRANSLATE.format(t.getMessage()), "DEBUG");
            }
        }

        if (Bukkit.getPluginManager().isPluginEnabled("FancyHolograms")) {
            anyPluginFound = true;
            try {
                it.orionstudios.hooks.holograms.FancyHologramsHook hook =
                        new it.orionstudios.hooks.holograms.FancyHologramsHook(plugin);
                if (target.equalsIgnoreCase("all")) {
                    hook.patchAllHologramsManual();
                    count += hook.listHologramNames().size();
                } else if (hook.patchHologram(target)) {
                    count++;
                }
            } catch (Throwable t) {
                plugin.logDebug(MpError.PKT_ERR_HOLO_COMMAND.format(t.getMessage()), "DEBUG");
            }
        }

        return anyPluginFound ? count : -1;
    }

    private int restoreHolograms() {
        boolean anyPluginFound = false;
        int count = 0;

        if (Bukkit.getPluginManager().isPluginEnabled("DecentHolograms")) {
            anyPluginFound = true;
            try {
                eu.decentsoftware.holograms.api.holograms.HologramManager manager =
                        eu.decentsoftware.holograms.api.DecentHologramsAPI.get().getHologramManager();
                it.orionstudios.hooks.holograms.DecentHologramsHook hook =
                        new it.orionstudios.hooks.holograms.DecentHologramsHook(plugin, manager);
                hook.restoreAllHolograms();
                count += hook.listHologramNames().size();
            } catch (Throwable t) {
                plugin.logDebug(MpError.PKT_ERR_HOLO_RESTORE.format(t.getMessage()), "DEBUG");
            }
        }

        if (Bukkit.getPluginManager().isPluginEnabled("FancyHolograms")) {
            anyPluginFound = true;
            try {
                it.orionstudios.hooks.holograms.FancyHologramsHook hook =
                        new it.orionstudios.hooks.holograms.FancyHologramsHook(plugin);
                hook.restoreAllHolograms();
                count += hook.listHologramNames().size();
            } catch (Throwable t) {
                plugin.logDebug(MpError.PKT_ERR_HOLO_RESTORE.format(t.getMessage()), "DEBUG");
            }
        }

        return anyPluginFound ? count : -1;
    }

    private boolean restoreSingleHologram(String name) {
        boolean restored = false;

        if (Bukkit.getPluginManager().isPluginEnabled("DecentHolograms")) {
            try {
                it.orionstudios.hooks.holograms.DecentHologramsHook hook =
                        new it.orionstudios.hooks.holograms.DecentHologramsHook(
                                plugin,
                                eu.decentsoftware.holograms.api.DecentHologramsAPI.get().getHologramManager()
                        );

                if (hook.listHologramNames().stream().anyMatch(n -> n.equalsIgnoreCase(name))) {
                    hook.restoreHologram(name);
                    restored = true;
                }
            } catch (Throwable t) {
                plugin.logDebug(MpError.PKT_ERR_HOLO_RESTORE.format(t.getMessage()), "DEBUG");
            }
        }

        if (Bukkit.getPluginManager().isPluginEnabled("FancyHolograms")) {
            try {
                it.orionstudios.hooks.holograms.FancyHologramsHook hook =
                        new it.orionstudios.hooks.holograms.FancyHologramsHook(plugin);

                if (hook.listHologramNames().stream().anyMatch(n -> n.equalsIgnoreCase(name))) {
                    hook.restoreHologram(name);
                    restored = true;
                }
            } catch (Throwable t) {
                plugin.logDebug(MpError.PKT_ERR_HOLO_RESTORE.format(t.getMessage()), "DEBUG");
            }
        }

        return restored;
    }

    private void processRestoreCommand(CommandSender sender, String[] args) {
        String prefix = plugin.getMessage("general.prefix");

        if (args.length == 2) {
            sender.sendMessage(prefix + plugin.getMessage("restore.start"));

            int hologramsRestored = restoreHolograms();
            int tabFilesRestored = restoreTabFiles(sender);

            sender.sendMessage(prefix + plugin.getMessage("restore.completed")
                    .replace("%holograms%", String.valueOf(Math.max(hologramsRestored, 0)))
                    .replace("%files%", String.valueOf(tabFilesRestored)));

            if (hologramsRestored < 0) {
                sender.sendMessage(prefix + plugin.getMessage("restore.no-hologram-plugin"));
            }
            return;
        }

        if (args[2].equalsIgnoreCase("tab")) {
            sender.sendMessage(prefix + plugin.getMessage("restore.tab-start"));

            int restored = restoreTabFiles(sender);

            sender.sendMessage(prefix + plugin.getMessage("restore.tab-completed")
                    .replace("%count%", String.valueOf(restored)));
            return;
        }

        if (args[2].equalsIgnoreCase("holograms")) {
            if (args.length < 4) {
                sender.sendMessage(prefix + plugin.getMessage("restore.hologram-usage"));
                return;
            }

            String hologramName = String.join(" ", Arrays.copyOfRange(args, 3, args.length));

            boolean restored = restoreSingleHologram(hologramName);

            if (restored) {
                sender.sendMessage(prefix + plugin.getMessage("restore.hologram-restored")
                        .replace("%name%", hologramName));
            } else {
                sender.sendMessage(prefix + plugin.getMessage("restore.hologram-not-found")
                        .replace("%name%", hologramName));
            }
            return;
        }

        ArrayList<String> messages = new ArrayList<>(
                plugin.getConfig().getStringList("restore.usage.lines")
        );

        for (String message : messages) {
            sender.sendMessage(prefix + message);
        }
    }

    private int restoreTabFiles(CommandSender sender) {
        String prefix = plugin.getMessage("general.prefix");
        File tabFolder = new File(plugin.getDataFolder().getParentFile(), "TAB");
        if (!tabFolder.exists()) return 0;

        int filesChanged = 0;
        for (String fname : new String[]{"config.yml", "scoreboard.yml"}) {
            File f = new File(tabFolder, fname);
            if (!f.exists()) continue;
            try {
                YamlConfiguration config = YamlConfiguration.loadConfiguration(f);
                boolean changed = restoreSectionRecursive(config);
                if (changed) {
                    config.save(f);
                    filesChanged++;
                }
            } catch (IOException e) {
                sender.sendMessage(prefix + "§cError,check the console or contant an Administrator.");
                plugin.logDebug(MpError.CCH_ERR.format(fname + ": " + e.getMessage()), "DEBUG");
            }
        }
        return filesChanged;
    }

    private boolean restoreSectionRecursive(org.bukkit.configuration.ConfigurationSection section) {
        boolean changed = false;
        for (String key : section.getKeys(false)) {
            Object val = section.get(key);
            if (val instanceof org.bukkit.configuration.ConfigurationSection sub) {
                if (restoreSectionRecursive(sub)) changed = true;
            } else if (val instanceof String s) {
                if ((s.contains("multiplanet_translate_") || s.contains("multiplanet_tabtranslate_"))) {
                    String restored = unwrapTabPlaceholders(s);
                    if (!restored.equals(s)) {
                        section.set(key, restored);
                        changed = true;
                    }
                }
            } else if (val instanceof List<?> list) {
                boolean listChanged = false;
                List<Object> newList = new ArrayList<>(list.size());
                for (Object item : list) {
                    if (item instanceof String s && (s.contains("multiplanet_translate_") || s.contains("multiplanet_tabtranslate_"))) {
                        String restored = unwrapTabPlaceholders(s);
                        newList.add(restored);
                        if (!restored.equals(s)) listChanged = true;
                    } else {
                        newList.add(item);
                    }
                }
                if (listChanged) {
                    section.set(key, newList);
                    changed = true;
                }
            }
        }
        return changed;
    }

    private String unwrapTabPlaceholders(String s) {
        Matcher m = MP_WRAP_PAT_CMD.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private boolean processAndNormalizeList(List<String> list) {
        boolean changed = false;

        for (int i = 0; i < list.size(); i++) {
            String line = list.get(i);
            if (line == null || line.isBlank() || (line.contains("multiplanet_translate_") || line.contains("multiplanet_tabtranslate_"))) continue;

            String prefixLayout = "";
            String workingLine = line;
            if (line.contains("|") && line.substring(0, Math.min(line.indexOf("|"), 4)).matches("^\\d+$")) {
                int pipeIndex = line.indexOf("|");
                prefixLayout = line.substring(0, pipeIndex + 1);
                workingLine = line.substring(pipeIndex + 1);
            }

            String updatedLine = prefixLayout + convertSingleString(workingLine);
            if (!updatedLine.equals(line)) {
                list.set(i, updatedLine);
                changed = true;
            }
        }
        return changed;
    }

    private String convertSingleString(String workingLine) {
        if (workingLine == null || workingLine.isBlank()) return workingLine;

        Matcher matcher = COLOR_AND_VAR_PATTERN.matcher(workingLine);
        StringBuilder finalizedLine = new StringBuilder();
        int lastEnd = 0;

        while (matcher.find()) {
            String textSegment = workingLine.substring(lastEnd, matcher.start());

            if (isCleanTextTraducibile(textSegment)) {
                finalizedLine.append(wrapWithPlaceholder(textSegment));
            } else {
                finalizedLine.append(textSegment);
            }

            finalizedLine.append(matcher.group());
            lastEnd = matcher.end();
        }

        String remainingText = workingLine.substring(lastEnd);
        if (isCleanTextTraducibile(remainingText)) {
            finalizedLine.append(wrapWithPlaceholder(remainingText));
        } else {
            finalizedLine.append(remainingText);
        }

        return finalizedLine.toString();
    }

    private boolean isCleanTextTraducibile(String text) {
        if (text == null) return false;
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return false;

        String stripped = ColorFormatter.strip(trimmed);
        if (stripped.trim().isEmpty()) return false;

        if (trimmed.matches("^[\\s_\\-|=+*•★$🪓✦🗡⚡⏳\\[\\](){}:❘;,./&§<>]*$")) return false;
        if (trimmed.matches("^\\d+$")) return false;
        if (trimmed.length() == 1 && "!?.文字/\\".contains(trimmed)) return false;

        return true;
    }

    private String wrapWithPlaceholder(String textSegment) {
        String leadingSpaces = textSegment.substring(0, textSegment.length() - textSegment.stripLeading().length());
        String trailingSpaces = textSegment.substring(textSegment.stripTrailing().length());
        String pureText = textSegment.trim();
        return leadingSpaces + "%multiplanet_tabtranslate_" + pureText + "%" + trailingSpaces;
    }

    private boolean shouldTranslate(String line) {
        if (line == null || line.isBlank()) return false;
        if ((line.contains("multiplanet_translate_") || line.contains("multiplanet_tabtranslate_"))) return false;

        String clean = VARIABLE_PATTERN.matcher(line).replaceAll("").trim();
        return isCleanTextTraducibile(clean);
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        if (args.length == 0) return Collections.emptyList();
        if (args.length == 1) {
            List<String> options = new ArrayList<>(plugin.getLanguages().codes());
            if (sender.hasPermission("multiplanet.admin")) options.add("admin");
            return suggest(args[0], options);
        }
        if (!args[0].equalsIgnoreCase("admin") || !sender.hasPermission("multiplanet.admin")) {
            return Collections.emptyList();
        }
        if (args.length == 2) {
            return suggest(args[1], Arrays.asList(
                    "chat", "tab", "holograms", "guis",
                    "bypasswords", "translator", "player",
                    "cache", "reload", "restore", "extensions"
            ));
        }
        String section = args[1].toLowerCase(Locale.ROOT);
        if (args.length == 3) {
            return switch (section) {
                case "chat" -> suggest(args[2], Arrays.asList("true", "false"));
                case "tab", "holograms" -> suggest(args[2], Arrays.asList("true", "false", "translate"));
                case "guis" -> suggest(args[2], Arrays.asList("true", "false", "inventory", "hotbar", "guis"));
                case "bypasswords" -> suggest(args[2], Arrays.asList("add", "remove"));
                case "translator" -> suggest(args[2], providerNames());
                case "player" -> suggest(args[2], Bukkit.getOnlinePlayers().stream().map(Player::getName).toList());
                case "cache" -> suggest(args[2], Arrays.asList("clear", "recovery"));
                case "restore" -> {
                    if (args.length == 3) {
                        yield suggest(args[2], Arrays.asList("holograms", "tab"));
                    }

                    if (args.length == 4 && args[2].equalsIgnoreCase("holograms")) {
                        List<String> holograms = new ArrayList<>();

                        if (Bukkit.getPluginManager().isPluginEnabled("DecentHolograms")) {
                            try {
                                var hook = new DecentHologramsHook(
                                        plugin,
                                        DecentHologramsAPI.get().getHologramManager()
                                );
                                holograms.addAll(hook.listHologramNames());
                            } catch (Throwable ignored) {}
                        }

                        if (Bukkit.getPluginManager().isPluginEnabled("FancyHolograms")) {
                            try {
                                var hook = new FancyHologramsHook(plugin);

                                hook.listHologramNames().forEach(name -> {
                                    if (holograms.stream().noneMatch(existing -> existing.equalsIgnoreCase(name))) {
                                        holograms.add(name);
                                    }
                                });
                            } catch (Throwable ignored) {}
                        }

                        yield suggest(args[3], holograms);
                    }

                    yield Collections.emptyList();
                }
                case "extensions" -> suggest(args[2], Arrays.asList(
                        "list", "info", "scan", "load", "unload",
                        "reload", "loadall", "help"
                ));
                default -> Collections.emptyList();
            };
        }
        if (args.length == 4) {
            return switch (section) {
                case "holograms" -> args[2].equalsIgnoreCase("translate") ? suggest(args[3], hologramNames()) : Collections.emptyList();
                case "guis" -> Arrays.asList("inventory", "hotbar", "guis").contains(args[2].toLowerCase(Locale.ROOT)) ? suggest(args[3], Arrays.asList("true", "false")) : Collections.emptyList();
                case "bypasswords" -> args[2].equalsIgnoreCase("remove") ? suggest(args[3], bypassSuggestions()) : Collections.emptyList();
                case "player" -> suggest(args[3], Arrays.asList("language", "history"));
                case "extensions" -> {
                    if (Arrays.asList(
                            "info", "load", "unload", "reload"
                    ).contains(args[2].toLowerCase(Locale.ROOT))) {

                        ExtensionManager manager = plugin.getExtensionManager();

                        yield manager == null
                                ? Collections.emptyList()
                                : suggest(args[3], manager.getExtensionIds());
                    }

                    yield Collections.emptyList();
                }
                default -> Collections.emptyList();
            };
        }
        if (section.equals("player") && args.length == 5 && args[3].equalsIgnoreCase("language")) {
            return suggest(args[4], Collections.singletonList("set"));
        }
        if (section.equals("player") && args.length == 6 && args[3].equalsIgnoreCase("language") && args[4].equalsIgnoreCase("set")) {
            return suggest(args[5], plugin.getLanguages().codes());
        }
        return Collections.emptyList();
    }

    private List<String> suggest(String typed, Collection<String> values) {
        List<String> matches = new ArrayList<>();
        StringUtil.copyPartialMatches(typed, new LinkedHashSet<>(values), matches);
        matches.sort(String.CASE_INSENSITIVE_ORDER);
        return matches;
    }

    /** Providers really registered by the engine, instead of a hardcoded list. */
    private List<String> providerNames() {
        if (plugin.getTranslationEngine() == null) return List.of("google-free", "mymemory", "google");
        List<String> names = plugin.getTranslationEngine().availableProviders();
        return names.isEmpty() ? List.of("google-free", "mymemory", "google") : names;
    }

    private List<String> bypassSuggestions() {
        List<String> words = new ArrayList<>(plugin.getConfig().getStringList("bypass_words"));
        words.add("all");
        return words;
    }

    private List<String> hologramNames() {
        long now = System.currentTimeMillis();

        if (now < hologramNamesCacheExpiry) {
            return cachedHologramNames;
        }

        Set<String> names = new LinkedHashSet<>();
        names.add("all");

        try {
            if (Bukkit.getPluginManager().isPluginEnabled("DecentHolograms")) {
                var hologramManager =
                        eu.decentsoftware.holograms.api.DecentHologramsAPI
                                .get().getHologramManager();

                names.addAll(
                        new it.orionstudios.hooks.holograms.DecentHologramsHook(
                                plugin, hologramManager
                        ).listHologramNames()
                );
            }
        } catch (Throwable e) {
            plugin.logDebug(MpError.PKT_ERR_HOLO.format(e.getMessage()), "DEBUG");
        }

        try {
            if (Bukkit.getPluginManager().isPluginEnabled("FancyHolograms")) {
                names.addAll(
                        new it.orionstudios.hooks.holograms.FancyHologramsHook(plugin)
                                .listHologramNames()
                );
            }
        } catch (Throwable e) {
            plugin.logDebug(MpError.PKT_ERR_HOLO.format(e.getMessage()), "DEBUG");
        }

        cachedHologramNames = List.copyOf(names);
        hologramNamesCacheExpiry = now + HOLOGRAM_CACHE_TTL;

        return cachedHologramNames;
    }

    private void performReload(CommandSender sender) {
        plugin.reloadPlugin();
        sender.sendMessage(plugin.getMessage("general.prefix") + plugin.getMessage("reload.success"));
        printReloadBanner();
    }

    private void printReloadBanner() {
        String RESET  = "\u001B[0m";
        String CYAN   = "\u001B[36m";
        String GREEN  = "\u001B[32m";
        String GRAY   = "\u001B[90m";
        String YELLOW = "\u001B[33m";
        String BLUE   = "\u001B[34m";

        System.out.println(CYAN + "[MultiPlanet] " + GRAY + "Attempting to reload configurations..." + RESET);
        System.out.println(GRAY + "--------------------------------------------------" + RESET);
        int playerCount = plugin.getServer().getOnlinePlayers().size();
        System.out.println(BLUE + "  » " + RESET + "Checking language for " + YELLOW + playerCount + RESET + " players...");
        System.out.println(GREEN + "    Done." + RESET);
        System.out.println();
        System.out.println(BLUE + "  » " + RESET + "Validating configuration files:");
        System.out.println(GRAY + "    • " + RESET + "config.yml      " + checkFile("config.yml"));
        System.out.println(GRAY + "    • " + RESET + "messages.yml      " + checkFile("messages.yml"));
        System.out.println(GRAY + "    • " + RESET + "languages.db    " + checkFile("languages.db"));
        System.out.println(GREEN + "    Done." + RESET);
        System.out.println(CYAN + "  All systems are now up to date." + RESET);
        System.out.println(GRAY + "--------------------------------------------------" + RESET);
    }

    private String checkFile(String name) {
        File f = new File(plugin.getDataFolder(), name);
        return f.exists() ? "\u001B[32m ✔" : "\u001B[31m ✘";
    }
}
