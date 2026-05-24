package it.orionstudios.hooks.holograms;

import eu.decentsoftware.holograms.api.DHAPI;
import eu.decentsoftware.holograms.api.holograms.Hologram;
import eu.decentsoftware.holograms.api.holograms.HologramLine;
import eu.decentsoftware.holograms.api.holograms.HologramManager;
import it.orionstudios.MultiPlanet;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

public class DecentHologramsHook implements HologramHook {
    private final MultiPlanet plugin;
    private final HologramManager hologramManager;

    public DecentHologramsHook(MultiPlanet plugin, HologramManager hManager) {
        this.plugin = plugin;
        this.hologramManager = hManager;
    }

    @Override
    public String getPluginName() { return "DecentHolograms"; }

    @Override
    public boolean isAvailable() {
        return Bukkit.getPluginManager().isPluginEnabled("DecentHolograms");
    }

    @Override
    public void patchHolograms(Player player) {
        // Recuperiamo tutti gli ologrammi registrati
        for (Hologram holo : hologramManager.getHolograms()) {

            for (int p = 0; p < holo.getPages().size(); p++) {
                for (int l = 0; l < holo.getPage(p).getLines().size(); l++) {
                    HologramLine line = holo.getPage(p).getLine(l);
                    String currentContent = line.getContent();

                    if (currentContent == null || currentContent.isEmpty()) continue;

                    // Evitiamo di trasformare in placeholder se lo è già
                    if (currentContent.contains("%multiplanet_translate_")) continue;

                    String newContent = "%multiplanet_translate_" + currentContent.replace("%", "___") + "%";
                    eu.decentsoftware.holograms.api.DHAPI.setHologramLine(holo, p, l, newContent);

                    plugin.logDebug("Holo lines transformation: " + holo.getName() + " -> " + newContent, "DEBUG");
                }
            }
            // Forza il refresh totale per tutti i player
            holo.updateAll();
        }
    }
}