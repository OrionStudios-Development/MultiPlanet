package it.orionstudios.commands;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.orionstudios.MultiPlanet;
import it.orionstudios.guis.ConfirmGui;
import it.orionstudios.guis.LanguageGui;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.util.StringUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

public class LanguageCommand implements CommandExecutor, TabCompleter {

    private final MultiPlanet plugin;
    private final File licenseFile;

    private String getSecretSalt() {
        StringBuilder sb = new StringBuilder();
        sb.append("Orion").append("Studio_");
        sb.append("#m9X!").append("7zK$");
        sb.append("pW2_").append("vL9@");
        sb.append("4NqE").append("*5bT");
        return sb.toString();
    }

    public LanguageCommand(MultiPlanet plugin) {
        this.plugin = plugin;
        this.licenseFile = new File(plugin.getDataFolder(), ".license.dat");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (args.length > 0) {
            String sub = args[0].toLowerCase();

            // Sotto-comando per la gestione della conversione automatica di TAB e Scoreboard
            if (sub.equals("tab")) {
                if (!sender.hasPermission("multiplanet.admin")) {
                    sender.sendMessage(plugin.getMessage("general.no-permission"));
                    return true;
                }
                if (args.length < 2 || !args[1].equalsIgnoreCase("translate")) {
                    sender.sendMessage("§c§lUso corretto: §7/lang " + sub + " translate");
                    return true;
                }
                processTabAutoTranslation(sender, sub);
                return true;
            }

            if (sub.equals("reload")) {
                if (sender instanceof Player && !sender.hasPermission("multiplanet.admin")) {
                    sender.sendMessage(plugin.getMessage("general.no-permission"));
                    return true;
                }
                performReload(sender);
                return true;
            }

            if (sub.equals("stats") && sender instanceof Player player) {
                if (!player.hasPermission("multiplanet.admin")) {
                    player.sendMessage(plugin.getMessage("general.no-permission"));
                    return true;
                }
                uploadStats(player);
                return true;
            }

            // Selezione lingua rapida per giocatori
            if (sender instanceof Player player && (sub.equals("it") || sub.equals("en") || sub.equals("es"))) {
                new ConfirmGui(plugin, sub).open(player);
                plugin.getAnalyticsManager().logJoin(player.getName(), sub, false);
                return true;
            }
        }

        if (sender instanceof Player player) {
            new LanguageGui(plugin, plugin.getDatabaseManager()).open(player);
        }
        return true;
    }

    /**
     * Esegue il parsing automatico dei file di configurazione di TAB inserendo i placeholder di MultiPlanet
     */
    private void processTabAutoTranslation(CommandSender sender, String type) {
        File tabFolder = new File(plugin.getDataFolder().getParentFile(), "TAB");
        if (!tabFolder.exists()) {
            sender.sendMessage("§c§lERRORE: §7La cartella del plugin TAB non è stata trovata.");
            return;
        }

        File targetFile = type.equals("tab")
                ? new File(tabFolder, "config.yml")
                : new File(tabFolder, "scoreboard.yml");

        if (!targetFile.exists()) {
            sender.sendMessage("§c§lERRORE: §7Il file " + targetFile.getName() + " non esiste.");
            return;
        }

        sender.sendMessage("§7Lettura e conversione mirata di §b" + targetFile.getName() + "§7 in corso...");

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
                                config.set(textPath, "%multiplanet_translate_" + textValue + "%");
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
                            config.set(titlePath, "%multiplanet_translate_" + titleValue + "%");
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
                sender.sendMessage("§a§lCOMPLETATO! §7File §b" + targetFile.getName() + "§7 convertito con successo.");
                sender.sendMessage("§eEsegui §f/tab reload §eper caricare le stringhe tradotte.");
            } else {
                sender.sendMessage("§eNessuna riga idonea trovata. Controlla che i testi non abbiano già i placeholder.");
            }

        } catch (IOException e) {
            sender.sendMessage("§cImpossibile salvare il file modificato: " + e.getMessage());
        }
    }

    private boolean processAndNormalizeList(List<String> list) {
        boolean changed = false;
        java.util.regex.Pattern variablePattern = java.util.regex.Pattern.compile("(%[^%]+%|&[0-9a-fk-orx]|&#[0-9a-f]{6})");

        for (int i = 0; i < list.size(); i++) {
            String line = list.get(i);
            if (line == null || line.isBlank() || line.contains("multiplanet_translate_")) continue;

            String prefixLayout = "";
            String workingLine = line;
            if (line.contains("|") && line.substring(0, Math.min(line.indexOf("|"), 4)).matches("^\\d+$")) {
                int pipeIndex = line.indexOf("|");
                prefixLayout = line.substring(0, pipeIndex + 1);
                workingLine = line.substring(pipeIndex + 1);
            }

            java.util.regex.Matcher matcher = variablePattern.matcher(workingLine);
            StringBuilder finalizedLine = new StringBuilder(prefixLayout);
            int lastEnd = 0;

            while (matcher.find()) {
                String textSegment = workingLine.substring(lastEnd, matcher.start());

                if (isCleanTextTraducibile(textSegment)) {
                    String leadingSpaces = textSegment.substring(0, textSegment.length() - textSegment.stripLeading().length());
                    String trailingSpaces = textSegment.substring(textSegment.stripTrailing().length());
                    String pureText = textSegment.trim();

                    finalizedLine.append(leadingSpaces)
                            .append("%multiplanet_translate_").append(pureText).append("%")
                            .append(trailingSpaces);
                } else {
                    finalizedLine.append(textSegment);
                }

                finalizedLine.append(matcher.group());
                lastEnd = matcher.end();
            }

            String remainingText = workingLine.substring(lastEnd);
            if (isCleanTextTraducibile(remainingText)) {
                String leadingSpaces = remainingText.substring(0, remainingText.length() - remainingText.stripLeading().length());
                String trailingSpaces = remainingText.substring(remainingText.stripTrailing().length());
                String pureText = remainingText.trim();

                finalizedLine.append(leadingSpaces)
                        .append("%multiplanet_translate_").append(pureText).append("%")
                        .append(trailingSpaces);
            } else {
                finalizedLine.append(remainingText);
            }

            String updatedLine = finalizedLine.toString();
            if (!updatedLine.equals(line)) {
                list.set(i, updatedLine);
                changed = true;
            }
        }
        return changed;
    }

    private boolean isCleanTextTraducibile(String text) {
        if (text == null) return false;
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return false;

        // AGGIORNATO: Esclude attivamente la sbarra / e le parentesi quadre/tonde isolate dal venire tradotte
        if (trimmed.matches("^[\\s_\\-|=+*•★$🪓✦🗡⚡⏳\\[\\](){}:❘;,./]*$")) return false;

        // Evita numeri isolati
        if (trimmed.matches("^\\d+$")) return false;

        // Evita che singole lettere di formattazione rimaste orfane vengano tradotte
        if (trimmed.length() == 1 && "!?.文字/\\".contains(trimmed)) return false;

        return true;
    }

    private boolean shouldTranslate(String line) {
        if (line == null || line.isBlank()) return false;
        if (line.contains("multiplanet_translate_")) return false;

        String clean = line.replaceAll("(%[^%]+%|&[0-9a-fk-orx]|&#[0-9a-f]{6})", "").trim();
        return isCleanTextTraducibile(clean);
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        List<String> completions = new ArrayList<>();
        if (args.length == 1) {
            List<String> options = new ArrayList<>(Arrays.asList("it", "en", "es"));
            if (sender.hasPermission("multiplanet.admin")) {
                options.addAll(Arrays.asList("reload", "stats", "link", "tab"));
            }
            StringUtil.copyPartialMatches(args[0], options, completions);
        } else if (args.length == 2 && sender.hasPermission("multiplanet.admin")) {
            if (args[0].equalsIgnoreCase("tab")) {
                List<String> options = Collections.singletonList("translate");
                StringUtil.copyPartialMatches(args[1], options, completions);
            }
        }
        return completions;
    }

    private void uploadStats(Player player) {
        player.sendMessage(plugin.getMessage("general.prefix") + "§7Syncing Analytics...");
        Map<String, Object> data = plugin.getAnalyticsManager().collect();
        String json = new Gson().toJson(data);

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://api.orionstudios.it/api/report"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

        client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenAccept(res -> {
                    if (res.statusCode() == 200) {
                        JsonObject responseObj = JsonParser.parseString(res.body()).getAsJsonObject();
                        String publicId = responseObj.get("publicId").getAsString();

                        player.sendMessage("§a§lSUCCESS, §7Your session is ready!");
                        player.sendMessage("§3§nhttps://stats.orionstudios.it/stats/?s=" + publicId);
                    } else {
                        player.sendMessage("§c§lERROR (MP-103). §7Codice VPS: " + res.statusCode());
                    }
                })
                .exceptionally(ex -> {
                    player.sendMessage("§c§lERROR (MP-103). §7Connection Failed");
                    plugin.getAnalyticsManager().logError("MP-HTTP-500", ex.getMessage());
                    return null;
                });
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
        System.out.println("");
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