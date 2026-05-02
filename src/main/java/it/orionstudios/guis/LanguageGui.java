package it.orionstudios.guis;

import it.orionstudios.MultiPlanet;
import it.orionstudios.database.DatabaseManager;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;

public class LanguageGui implements Listener {

    private final MultiPlanet plugin;
    private final DatabaseManager database;

    // Texture delle teste
    private final String IT_HEAD = "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvODVjZTg5MjIzZmE0MmZlMDZhZDY1ZDhkNDRjYTQxMmFlODk5YzgzMTMwOWQ2ODkyNGRmZTBkMTQyZmRiZWVhNCJ9fX0=";
    private final String EN_HEAD = "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvODgzMWM3M2Y1NDY4ZTg4OGMzMDE5ZTI4NDdlNDQyZGZhYTg4ODk4ZDUwY2NmMDFmZDJmOTE0YWY1NDRkNTM2OCJ9fX0=";
    private final String ES_HEAD = "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvMzJiZDQ1MjE5ODMzMDllMGFkNzZjMWVlMjk4NzQyODc5NTdlYzNkOTZmOGQ4ODkzMjRkYThjODg3ZTQ4NWVhOCJ9fX0=";

    public LanguageGui(MultiPlanet plugin, DatabaseManager dbManager) {
        this.plugin = plugin;
        this.database = dbManager;
    }

    public void open(Player p) {
        String title = plugin.getMessage("language.gui-title");
        Inventory inv = Bukkit.createInventory(null, 54, title);
        ItemStack filler = createItem(Material.GRAY_STAINED_GLASS_PANE, " ");
        ItemStack border = createItem(Material.CYAN_STAINED_GLASS_PANE, " ");

        for (int i = 0; i < 54; i++) inv.setItem(i, filler);
        int[] cyanSlots = {0, 1, 7, 8, 9, 17, 18, 26, 27, 35, 36, 44, 45, 46, 52, 53};
        for (int i : cyanSlots) inv.setItem(i, border);
        inv.setItem(4, createInfoItem(Material.NETHER_STAR, "&#3498db&lMULTIPLANET NETWORK",
                "&7Welcome to our translation system.",
                "&7Select your language to customize",
                "&7your global experience.",
                "",
                "&fStatus: &a&lACTIVE"));

        inv.setItem(20, createInfoItem(Material.BOOK, "&e&lWHAT IS THIS?",
                "&7This plugin translates all",
                "&7server messages and chat",
                "&7directly into your preferred language.",
                "",
                "&6• &fReal-time translations"));

        inv.setItem(24, createInfoItem(Material.PAPER, "&a&lHOW TO USE",
                "&7Click on one of the flags below.",
                "&7The system will instantly update",
                "&7your profile and save it online.",
                "",
                "&2• &fNo restart required"));
        inv.setItem(39, langItem("&#2ecc71&l» &a&lITALIANO &2&l«", "it", IT_HEAD,
                "&7Scegliendo questa lingua otterrai",
                "&7la traduzione completa di ogni",
                "&7messaggio di sistema in &fItaliano&7.",
                "",
                "&2&nClicca per confermare"));

        inv.setItem(40, langItem("&#3498db&l» &3&lENGLISH &#3498db&l«", "en", EN_HEAD,
                "&7By selecting this language, you",
                "&7will receive all system messages",
                "&7translated into &fEnglish&7.",
                "",
                "&3&nClick to confirm"));

        inv.setItem(41, langItem("&#f1c40f&l» &6&lESPAÑOL &e&l«", "es", ES_HEAD,
                "&7Al seleccionar este idioma, recibirás",
                "&7todos los mensajes del sistema",
                "&7traducidos al &fEspañol&7.",
                "",
                "&6&nHaz clic para confirmar"));

        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.BLOCK_CHEST_OPEN, 1f, 1.2f);
    }

    private ItemStack langItem(String name, String code, String texture, String... loreLines) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) item.getItemMeta();

        meta.setDisplayName(MultiPlanet.colorize(name));
        List<String> lore = new ArrayList<>();
        lore.add("");
        for (String line : loreLines) lore.add(MultiPlanet.colorize(line));
        lore.add("");
        lore.add("§8Value: §7" + code.toUpperCase());
        meta.setLore(lore);

        com.destroystokyo.paper.profile.PlayerProfile profile = Bukkit.createProfile(UUID.randomUUID(), "");
        profile.setProperty(new com.destroystokyo.paper.profile.ProfileProperty("textures", texture));
        meta.setPlayerProfile(profile);

        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createInfoItem(Material mat, String name, String... loreLines) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MultiPlanet.colorize(name));
        List<String> lore = new ArrayList<>();
        lore.add("");
        for (String line : loreLines) lore.add(MultiPlanet.colorize(line));
        lore.add("");
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createItem(Material mat, String name) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler
    public void click(InventoryClickEvent e) {
        if (!e.getView().getTitle().equals(plugin.getMessage("language.gui-title"))) return;
        e.setCancelled(true);

        ItemStack clicked = e.getCurrentItem();
        if (clicked == null || clicked.getType() != Material.PLAYER_HEAD) return;

        Player p = (Player) e.getWhoClicked();
        String displayName = clicked.getItemMeta().getDisplayName();

        String langCode = "en";
        String cleanName = "English";

        if (displayName.contains("ITALIANO")) {
            langCode = "it";
            cleanName = "Italiano";
        } else if (displayName.contains("ESPAÑOL")) {
            langCode = "es";
            cleanName = "Español";
        }
        database.updatePlayerLanguage(p.getUniqueId(), langCode);
        p.closeInventory();
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.5f);

        String prefix = plugin.getMessage("general.prefix");
        String rawMsg = plugin.getMessage("language.updated");
        String msgWithPlaceholder = rawMsg.replace("%language%", cleanName);
        plugin.getTranslationEngine().translate("en", langCode, msgWithPlaceholder)
                .thenAccept(translatedMsg -> {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        p.sendMessage("");
                        p.sendMessage(prefix + MultiPlanet.colorize(translatedMsg));
                        p.sendMessage("");
                    });
                });
        plugin.getAnalyticsManager().logJoin(p.getName(), langCode, false);
    }
}