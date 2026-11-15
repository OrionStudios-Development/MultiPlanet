package it.orionstudios.guis;

import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class LanguageGui implements Listener {

    private final MultiPlanet plugin;
    private final DatabaseManager database;

    public LanguageGui(MultiPlanet plugin, DatabaseManager dbManager) {
        this.plugin = plugin;
        this.database = dbManager;
    }

    public void open(Player p) {
        ConfigurationSection config = plugin.getConfig().getConfigurationSection("guis.language");
        if (config == null) return;

        String title = MultiPlanet.colorize(config.getString("title", "&8Select your Language"));
        int rows = config.getInt("rows", 6) * 9;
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
            for (String key : List.of("star-info", "what-is-this", "how-to-use")) {
                ConfigurationSection itemSec = sysItems.getConfigurationSection(key);
                if (itemSec == null) continue;

                int slot = itemSec.getInt("slot", -1);
                Material mat = Material.matchMaterial(itemSec.getString("material", "STONE"));
                String name = MultiPlanet.colorize(itemSec.getString("name", ""));
                List<String> lore = itemSec.getStringList("lore");

                if (slot >= 0 && slot < rows) {
                    inv.setItem(slot, createInfoItem(mat, name, lore));
                }
            }

            if (plugin.getExtensionManager() != null) {
                int fallbackSlot = 0;
                for (var language : plugin.getExtensionManager().getRegisteredLanguages()) {
                    ConfigurationSection languageSection = sysItems.getConfigurationSection("lang-" + language.code());
                    if (languageSection != null) {
                        setupLangHead(inv, languageSection, language.code(), rows);
                    } else if (!List.of("it", "en", "es").contains(language.code())) {
                        while (fallbackSlot < rows && inv.getItem(fallbackSlot) != null) fallbackSlot++;
                        if (fallbackSlot < rows) {
                            inv.setItem(fallbackSlot++, langItem("§e" + language.nativeName(), language.code(), "", List.of("§7" + language.displayName(), "§8Select this language")));
                        }
                    }
                }
            }
        }

        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.BLOCK_CHEST_OPEN, 1f, 1.2f);
    }

    private void setupLangHead(Inventory inv, ConfigurationSection sec, String code, int maxSlots) {
        if (sec == null) return;
        int slot = sec.getInt("slot", -1);
        if (slot < 0 || slot >= maxSlots) return;

        String name = MultiPlanet.colorize(sec.getString("name", code.toUpperCase()));
        String texture = sec.getString("texture", "");
        List<String> loreLines = sec.getStringList("lore");

        inv.setItem(slot, langItem(name, code, texture, loreLines));
    }

    private ItemStack langItem(String name, String code, String texture, List<String> loreLines) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) item.getItemMeta();
        if (meta == null) return item;

        meta.setDisplayName(name);
        List<String> lore = new ArrayList<>();
        lore.add("");
        for (String line : loreLines) lore.add(MultiPlanet.colorize(line));
        lore.add("");
        lore.add("§8Value: §7" + code.toUpperCase());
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

    @EventHandler
    public void click(InventoryClickEvent e) {
        ConfigurationSection config = plugin.getConfig().getConfigurationSection("guis.language");
        if (config == null) return;
        String title = MultiPlanet.colorize(config.getString("title", ""));
        if (!e.getView().getTitle().equals(title)) return;
        e.setCancelled(true);

        ItemStack clicked = e.getCurrentItem();
        if (clicked == null || clicked.getType() != Material.PLAYER_HEAD) return;

        ItemMeta meta = clicked.getItemMeta();
        if (meta == null || !meta.hasLore()) return;

        List<String> lore = meta.getLore();
        if (lore == null || lore.isEmpty()) return;

        String valueLine = null;
        for (String line : lore) {
            if (line.contains("Value: ")) {
                valueLine = line;
                break;
            }
        }
        if (valueLine == null) return;

        String[] parts = valueLine.split("Value: ");
        if (parts.length < 2) return;

        String langCode = ChatColor.stripColor(parts[1]).trim().toLowerCase();
        if (langCode.isEmpty()) return;

        Player p = (Player) e.getWhoClicked();
        p.closeInventory();
        new ConfirmGui(plugin, langCode).open(p);
    }
}