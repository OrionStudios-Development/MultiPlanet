package it.orionstudios.guis;

import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import it.orionstudios.languages.LanguageRegistry;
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
import java.util.Locale;
import java.util.UUID;

/**
 * Language selection menu, built from {@link LanguageRegistry} instead of three fixed heads, with
 * pages when the declared languages do not fit on one row.
 */
public class LanguageGui implements Listener {

    private static final List<Integer> DEFAULT_SLOTS = List.of(37, 38, 39, 40, 41, 42, 43);
    private static final String VALUE_MARKER = "Value: ";
    private static final String PAGE_MARKER = "Page: ";

    private final MultiPlanet plugin;
    private final DatabaseManager database;

    public LanguageGui(MultiPlanet plugin, DatabaseManager dbManager) {
        this.plugin = plugin;
        this.database = dbManager;
    }

    public void open(Player player) {
        open(player, 0);
    }

    public void open(Player player, int page) {
        ConfigurationSection config = plugin.getConfig().getConfigurationSection("guis.language");
        if (config == null) return;

        String title = MultiPlanet.colorize(config.getString("title", "&8Select your Language"));
        int size = Math.max(9, Math.min(54, config.getInt("rows", 6) * 9));
        Inventory inv = Bukkit.createInventory(null, size, title);

        drawCustomItems(inv, config.getConfigurationSection("custom-items"), size);

        ConfigurationSection sysItems = config.getConfigurationSection("system-items");
        drawInfoItems(inv, sysItems, size);

        List<Integer> slots = languageSlots(config, size);
        List<LanguageRegistry.Language> languages = plugin.getLanguages().all();

        int pageSize = Math.max(1, slots.size());
        int pages = Math.max(1, (int) Math.ceil(languages.size() / (double) pageSize));
        int current = Math.max(0, Math.min(page, pages - 1));

        int from = current * pageSize;
        int to = Math.min(languages.size(), from + pageSize);
        List<LanguageRegistry.Language> visible = languages.subList(from, to);

        // centred inside the available slots, so three languages keep the original layout
        int offset = Math.max(0, (slots.size() - visible.size()) / 2);
        for (int i = 0; i < visible.size(); i++) {
            int slot = slots.get(Math.min(slots.size() - 1, offset + i));
            inv.setItem(slot, languageItem(visible.get(i)));
        }

        if (pages > 1) {
            drawPageButton(inv, sysItems, size, "previous-page", 45, current - 1, current > 0,
                    "&e&l« PREVIOUS PAGE", current, pages);
            drawPageButton(inv, sysItems, size, "next-page", 53, current + 1, current < pages - 1,
                    "&e&lNEXT PAGE »", current, pages);
        }

        player.openInventory(inv);
        player.playSound(player.getLocation(), Sound.BLOCK_CHEST_OPEN, 1f, 1.2f);
    }

    private List<Integer> languageSlots(ConfigurationSection config, int size) {
        List<Integer> configured = config.getIntegerList("language-slots");
        List<Integer> slots = new ArrayList<>();

        for (int slot : configured.isEmpty() ? DEFAULT_SLOTS : configured) {
            if (slot >= 0 && slot < size && !slots.contains(slot)) slots.add(slot);
        }

        if (slots.isEmpty()) {
            for (int slot : DEFAULT_SLOTS) if (slot < size) slots.add(slot);
        }
        if (slots.isEmpty()) slots.add(size / 2);
        return slots;
    }

    private void drawCustomItems(Inventory inv, ConfigurationSection customItems, int size) {
        if (customItems == null) return;

        for (String key : customItems.getKeys(false)) {
            ConfigurationSection itemSec = customItems.getConfigurationSection(key);
            if (itemSec == null) continue;

            Material mat = Material.matchMaterial(itemSec.getString("material", "AIR"));
            if (mat == null || mat == Material.AIR) continue;

            ItemStack item = createInfoItem(mat,
                    MultiPlanet.colorize(itemSec.getString("name", " ")),
                    itemSec.getStringList("lore"));

            for (int slot : itemSec.getIntegerList("slots")) {
                if (slot >= 0 && slot < size) inv.setItem(slot, item);
            }
        }
    }

    private void drawInfoItems(Inventory inv, ConfigurationSection sysItems, int size) {
        if (sysItems == null) return;

        for (String key : List.of("star-info", "what-is-this", "how-to-use")) {
            ConfigurationSection itemSec = sysItems.getConfigurationSection(key);
            if (itemSec == null) continue;

            int slot = itemSec.getInt("slot", -1);
            if (slot < 0 || slot >= size) continue;

            Material mat = Material.matchMaterial(itemSec.getString("material", "STONE"));
            inv.setItem(slot, createInfoItem(mat == null ? Material.STONE : mat,
                    MultiPlanet.colorize(itemSec.getString("name", "")),
                    itemSec.getStringList("lore")));
        }
    }

    private void drawPageButton(Inventory inv, ConfigurationSection sysItems, int size, String key,
                                int defaultSlot, int targetPage, boolean active,
                                String defaultName, int current, int pages) {
        ConfigurationSection section = sysItems == null ? null : sysItems.getConfigurationSection(key);

        int slot = section == null ? defaultSlot : section.getInt("slot", defaultSlot);
        if (slot < 0 || slot >= size) return;

        Material material = Material.matchMaterial(section == null
                ? "ARROW" : section.getString("material", "ARROW"));
        if (material == null || material == Material.AIR) material = Material.ARROW;

        String name = section == null ? defaultName : section.getString("name", defaultName);

        List<String> lore = new ArrayList<>();
        lore.add("");
        lore.add(MultiPlanet.colorize("&7Page &f" + (current + 1) + "&7/&f" + pages));
        lore.add("");
        lore.add(ChatColor.DARK_GRAY + PAGE_MARKER + ChatColor.GRAY + (active ? targetPage : current));

        ItemStack item = new ItemStack(active ? material : Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(MultiPlanet.colorize(active ? name : "&8" + ChatColor.stripColor(MultiPlanet.colorize(name))));
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        inv.setItem(slot, item);
    }

    private ItemStack languageItem(LanguageRegistry.Language language) {
        ItemStack item = new ItemStack(language.material());
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        meta.setDisplayName(MultiPlanet.colorize(language.itemName()));

        List<String> lore = new ArrayList<>();
        lore.add("");
        for (String line : language.lore()) lore.add(MultiPlanet.colorize(line));
        lore.add("");
        lore.add(ChatColor.DARK_GRAY + VALUE_MARKER + ChatColor.GRAY + language.code().toUpperCase(Locale.ROOT));
        meta.setLore(lore);

        if (meta instanceof SkullMeta skullMeta && !language.texture().isBlank()) {
            com.destroystokyo.paper.profile.PlayerProfile profile =
                    Bukkit.createProfile(UUID.randomUUID(), "");
            profile.setProperty(new com.destroystokyo.paper.profile.ProfileProperty(
                    "textures", language.texture()));
            skullMeta.setPlayerProfile(profile);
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
        if (clicked == null || clicked.getType() == Material.AIR) return;

        ItemMeta meta = clicked.getItemMeta();
        if (meta == null || !meta.hasLore()) return;

        List<String> lore = meta.getLore();
        if (lore == null || lore.isEmpty()) return;

        Player player = (Player) e.getWhoClicked();

        String page = marker(lore, PAGE_MARKER);
        if (page != null) {
            try {
                open(player, Integer.parseInt(page));
            } catch (NumberFormatException ignored) {
                // a decorative item that happens to carry the marker
            }
            return;
        }

        String code = marker(lore, VALUE_MARKER);
        if (code == null || code.isEmpty()) return;

        String language = code.toLowerCase(Locale.ROOT);
        if (!plugin.getLanguages().isSupported(language)) return;

        player.closeInventory();
        new ConfirmGui(plugin, language).open(player);
    }

    private String marker(List<String> lore, String prefix) {
        for (String line : lore) {
            if (line == null || !line.contains(prefix)) continue;
            String[] parts = line.split(prefix);
            if (parts.length < 2) continue;
            return ChatColor.stripColor(parts[1]).trim();
        }
        return null;
    }
}
