package it.orionstudios.guis;

import it.orionstudios.MultiPlanet;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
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

public class ConfirmGui implements Listener {

    private final MultiPlanet plugin;
    private final String targetLang;
    private final String title;

    public ConfirmGui(MultiPlanet plugin, String targetLang) {
        this.plugin = plugin;
        this.targetLang = targetLang;
        this.title = MultiPlanet.colorize("&8Confirm: " + targetLang.toUpperCase());
    }

    public void open(Player player) {
        // Usiamo 27 slot per compattezza ma con stile
        Inventory inv = Bukkit.createInventory(null, 27, title);

        ItemStack filler = createItem(Material.GRAY_STAINED_GLASS_PANE, " ");
        ItemStack border = createItem(Material.CYAN_STAINED_GLASS_PANE, " ");

        // Riempimento e bordi stile LanguageGui
        for (int i = 0; i < 27; i++) inv.setItem(i, filler);
        int[] borderSlots = {0, 1, 7, 8, 9, 17, 18, 19, 25, 26};
        for (int i : borderSlots) inv.setItem(i, border);

        // Centro: La testa della lingua scelta con Lore dettagliata
        inv.setItem(13, getLangHead());

        // Destra: Conferma (Pannello verde con icona)
        inv.setItem(15, createInfoItem(Material.LIME_STAINED_GLASS_PANE, "&a&lCONFIRM SELECTION",
                "&7Click here to apply the",
                "&7new language settings.",
                "",
                "&2&n» Click to save"));

        // Sinistra: Annulla (Pannello rosso con icona)
        inv.setItem(11, createInfoItem(Material.RED_STAINED_GLASS_PANE, "&c&lCANCEL ACTION",
                "&7Go back to the main menu",
                "&7without changing anything.",
                "",
                "&4&n» Click to go back"));

        // Elementi decorativi extra
        inv.setItem(4, createItem(Material.NETHER_STAR, "&b&lSYSTEM CONFIRMATION"));

        player.openInventory(inv);
        player.playSound(player.getLocation(), Sound.BLOCK_CHEST_OPEN, 1f, 1.5f);

        // Registriamo il listener solo per questa istanza
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!e.getView().getTitle().equals(title)) return;
        e.setCancelled(true);

        Player p = (Player) e.getWhoClicked();
        ItemStack item = e.getCurrentItem();
        if (item == null || item.getType() == Material.GRAY_STAINED_GLASS_PANE) return;

        if (item.getType() == Material.LIME_STAINED_GLASS_PANE) {
            // Conferma
            plugin.getDatabaseManager().updatePlayerLanguage(p.getUniqueId(), targetLang);
            p.closeInventory();
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.5f);

            String prefix = plugin.getMessage("general.prefix");
            String rawMsg = plugin.getMessage("language.updated");

            String cleanName = targetLang.equalsIgnoreCase("it") ? "Italiano" :
                    targetLang.equalsIgnoreCase("es") ? "Español" : "English";

            String msgWithPlaceholder = rawMsg.replace("%language%", cleanName);

            plugin.getTranslationEngine().translate("en", targetLang, msgWithPlaceholder)
                    .thenAccept(translatedMsg -> {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (p.isOnline()) {
                                p.sendMessage("");
                                p.sendMessage(prefix + MultiPlanet.colorize(translatedMsg));
                                p.sendMessage("");
                            }
                        });
                    });

        } else if (item.getType() == Material.RED_STAINED_GLASS_PANE || item.getType() == Material.PLAYER_HEAD) {
            // Torna alla GUI principale
            p.closeInventory();
            new LanguageGui(plugin, plugin.getDatabaseManager()).open(p);
        }

        // Unregister per evitare memory leak
        InventoryClickEvent.getHandlerList().unregister(this);
    }

    private ItemStack getLangHead() {
        String texture = switch (targetLang.toLowerCase()) {
            case "it" -> "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvODVjZTg5MjIzZmE0MmZlMDZhZDY1ZDhkNDRjYTQxMmFlODk5YzgzMTMwOWQ2ODkyNGRmZTBkMTQyZmRiZWVhNCJ9fX0=";
            case "es" -> "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvMzJiZDQ1MjE5ODMzMDllMGFkNzZjMWVlMjk4NzQyODc5NTdlYzNkOTZmOGQ4ODkzMjRkYThjODg3ZTQ4NWVhOCJ9fX0=";
            default -> "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvODgzMWM3M2Y1NDY4ZTg4OGMzMDE5ZTI4NDdlNDQyZGZhYTg4ODk4ZDUwY2NmMDFmZDJmOTE0YWY1NDRkNTM2OCJ9fX0=";
        };

        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) item.getItemMeta();
        meta.setDisplayName(MultiPlanet.colorize("&e&lTarget Language: &6" + targetLang.toUpperCase()));

        List<String> lore = new ArrayList<>();
        lore.add("");
        lore.add(MultiPlanet.colorize("&7You are about to change your"));
        lore.add(MultiPlanet.colorize("&7global language to &f" + targetLang.toUpperCase() + "&7."));
        lore.add("");
        lore.add(MultiPlanet.colorize("&8ID: " + targetLang.toLowerCase()));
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
        meta.setDisplayName(MultiPlanet.colorize(name));
        item.setItemMeta(meta);
        return item;
    }
}