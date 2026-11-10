package it.orionstudios.guis;

import it.orionstudios.MultiPlanet;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;

public class ConfirmGuiListener implements Listener {

    private final MultiPlanet plugin;

    public ConfirmGuiListener(MultiPlanet plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        String title = e.getView().getTitle();
        if (!title.contains("Confirm:")) return;
        e.setCancelled(true);

        Player p = (Player) e.getWhoClicked();
        int clickedSlot = e.getRawSlot();
        String langCode = null;
        String cleanTitle = org.bukkit.ChatColor.stripColor(title);
        if (cleanTitle.startsWith("Confirm: ")) {
            langCode = cleanTitle.substring("Confirm: ".length()).trim().toLowerCase();
        }
        if (langCode == null || langCode.isEmpty()) return;

        int confirmSlot = plugin.getConfig().getInt("guis.confirm.system-items.confirm-button.slot");
        int cancelSlot = plugin.getConfig().getInt("guis.confirm.system-items.cancel-button.slot");
        int headSlot = plugin.getConfig().getInt("guis.confirm.system-items.target-head.slot");

        if (clickedSlot == confirmSlot) {
            plugin.getDatabaseManager().updatePlayerLanguage(p.getUniqueId(), langCode);

            p.closeInventory();
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.5f);

            String prefix = plugin.getMessage("general.prefix");
            String rawMsg = plugin.getMessage("language.updated");

            String cleanName = langCode.equalsIgnoreCase("it") ? "Italiano" :
                    langCode.equalsIgnoreCase("es") ? "Español" : "English";

            String msgWithPlaceholder = rawMsg.replace("%language%", cleanName);

            plugin.getTranslationEngine().translateWithContext("en", langCode, msgWithPlaceholder, p.getUniqueId(), p.getName(), true)
                    .thenAccept(translatedMsg -> {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (p.isOnline()) {
                                p.sendMessage("");
                                p.sendMessage(prefix + MultiPlanet.colorize(translatedMsg));
                                p.sendMessage("");
                            }
                        });
                    });

        } else if (clickedSlot == cancelSlot || clickedSlot == headSlot) {
            p.closeInventory();
            new LanguageGui(plugin, plugin.getDatabaseManager()).open(p);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
    }
}