package it.orionstudios.guis;

import it.orionstudios.MultiPlanet;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class ConfirmGui {

    private final MultiPlanet plugin;
    private final String targetLang;
    private final String title;

    public ConfirmGui(MultiPlanet plugin, String targetLang) {
        this.plugin = plugin;
        this.targetLang = targetLang;

        ConfigurationSection config = plugin.getConfig().getConfigurationSection("guis.confirm");
        String rawTitle = config != null ? config.getString("title", "&8Confirm: %language%") : "&8Confirm: %language%";
        String languageLabel = plugin.getExtensionManager() == null ? targetLang.toUpperCase() : plugin.getExtensionManager().getLanguageDefinition(targetLang).map(it.orionstudios.extensions.api.LanguageDefinition::nativeName).orElse(targetLang.toUpperCase());
        this.title = MultiPlanet.colorize(rawTitle.replace("%language%", languageLabel));
    }

    public String getTargetLang() {
        return targetLang;
    }

    public void open(Player player) {
        ConfigurationSection config = plugin.getConfig().getConfigurationSection("guis.confirm");
        if (config == null) return;

        int rows = config.getInt("rows", 3) * 9;
        Inventory inv = Bukkit.createInventory(null, rows, title);

        ConfigurationSection customItems = config.getConfigurationSection("custom-items");
        if (customItems != null) {
            for (String key : customItems.getKeys(false)) {
                ConfigurationSection itemSec = customItems.getConfigurationSection(key);
                if (itemSec == null) continue;

                Material mat = Material.matchMaterial(itemSec.getString("material", "AIR"));
                if (mat == null || mat == Material.AIR) continue;

                String name = MultiPlanet.colorize(itemSec.getString("name", " "));
                List<String> loreLines = itemSec.getStringList("lore");
                ItemStack item = createInfoItem(mat, name, loreLines);

                List<Integer> slots = itemSec.getIntegerList("slots");
                for (int slot : slots) {
                    if (slot >= 0 && slot < rows) inv.setItem(slot, item);
                }
            }
        }

        ConfigurationSection sysItems = config.getConfigurationSection("system-items");
        if (sysItems != null) {
            ConfigurationSection starSec = sysItems.getConfigurationSection("decor-star");
            if (starSec != null) {
                inv.setItem(starSec.getInt("slot", 4), createInfoItem(
                        Material.matchMaterial(starSec.getString("material", "NETHER_STAR")),
                        MultiPlanet.colorize(starSec.getString("name", "")),
                        starSec.getStringList("lore")
                ));
            }

            ConfigurationSection confirmSec = sysItems.getConfigurationSection("confirm-button");
            if (confirmSec != null) {
                inv.setItem(confirmSec.getInt("slot", 15), createInfoItem(
                        Material.matchMaterial(confirmSec.getString("material", "LIME_STAINED_GLASS_PANE")),
                        MultiPlanet.colorize(confirmSec.getString("name", "")),
                        confirmSec.getStringList("lore")
                ));
            }

            ConfigurationSection cancelSec = sysItems.getConfigurationSection("cancel-button");
            if (cancelSec != null) {
                inv.setItem(cancelSec.getInt("slot", 11), createInfoItem(
                        Material.matchMaterial(cancelSec.getString("material", "RED_STAINED_GLASS_PANE")),
                        MultiPlanet.colorize(cancelSec.getString("name", "")),
                        cancelSec.getStringList("lore")
                ));
            }

            ConfigurationSection headSec = sysItems.getConfigurationSection("target-head");
            if (headSec != null) {
                inv.setItem(headSec.getInt("slot", 13), getLangHead());
            }
        }

        player.openInventory(inv);
        player.playSound(player.getLocation(), Sound.BLOCK_CHEST_OPEN, 1f, 1.5f);
    }

    public ItemStack getLangHead() {
        ConfigurationSection langConfig = plugin.getConfig().getConfigurationSection("guis.language.system-items");
        String texture = "";
        if (langConfig != null) {
            ConfigurationSection sec = langConfig.getConfigurationSection("lang-" + targetLang.toLowerCase());
            if (sec != null) texture = sec.getString("texture", "");
        }

        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) item.getItemMeta();
        if (meta == null) return item;

        String languageLabel = plugin.getExtensionManager() == null ? targetLang.toUpperCase() : plugin.getExtensionManager().getLanguageDefinition(targetLang).map(it.orionstudios.extensions.api.LanguageDefinition::nativeName).orElse(targetLang.toUpperCase());
        meta.setDisplayName(MultiPlanet.colorize("&e&lTarget Language: &6" + languageLabel));

        List<String> lore = new ArrayList<>();
        lore.add("");
        lore.add(MultiPlanet.colorize("&7You are about to change your"));
        lore.add(MultiPlanet.colorize("&7global language to &f" + languageLabel + "&7."));
        lore.add("");
        lore.add(MultiPlanet.colorize("&8ID: " + targetLang.toLowerCase()));
        meta.setLore(lore);

        if (!texture.isEmpty()) {
            com.destroystokyo.paper.profile.PlayerProfile profile = Bukkit.createProfile(UUID.randomUUID(), "");
            profile.setProperty(new com.destroystokyo.paper.profile.ProfileProperty("textures", texture));
            meta.setPlayerProfile(profile);
        }

        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createInfoItem(Material mat, String name, List<String> loreLines) {
        if (mat == null) mat = Material.STONE;
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        meta.setDisplayName(name);
        if (loreLines != null && !loreLines.isEmpty()) {
            List<String> lore = new ArrayList<>();
            for (String line : loreLines) lore.add(MultiPlanet.colorize(line));
            meta.setLore(lore);
        }
        item.setItemMeta(meta);
        return item;
    }
}