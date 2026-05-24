package it.orionstudios.hooks.holograms;

import de.oliver.fancyholograms.api.FancyHologramsPlugin;
import de.oliver.fancyholograms.api.hologram.Hologram;
import de.oliver.fancyholograms.api.data.TextHologramData;
import it.orionstudios.MultiPlanet;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

public class FancyHologramsHook implements HologramHook {
    private final MultiPlanet plugin;

    public FancyHologramsHook(MultiPlanet plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getPluginName() { return "FancyHolograms"; }

    @Override
    public boolean isAvailable() {
        return Bukkit.getPluginManager().isPluginEnabled("FancyHolograms");
    }

    @Override
    public void patchHolograms(Player player) {
        for (Hologram holo : FancyHologramsPlugin.get().getHologramManager().getHolograms()) {
            if (holo.getData() instanceof TextHologramData textData) {
                List<String> currentLines = textData.getText();
                List<String> newLines = new ArrayList<>();
                boolean wasModified = false;

                for (String line : currentLines) {
                    if (line == null || line.isEmpty()) {
                        newLines.add(line);
                        continue;
                    }

                    // Evitiamo loop se è già stato patchato
                    if (line.contains("%multiplanet_translate_")) {
                        newLines.add(line);
                        continue;
                    }

                    // FIX: Usiamo lo stesso identico standard di DecentHolograms!
                    // Sostituiamo i % con ___ in modo che MultiPlanetExpansion possa leggerli correttamente.
                    String newContent = "%multiplanet_translate_" + line.replace("%", "___") + "%";
                    newLines.add(newContent);
                    wasModified = true;

                    plugin.logDebug("FancyHolo lines transformation: " + holo.getData().getName() + " -> " + newContent, "DEBUG");
                }

                if (wasModified) {
                    textData.setText(newLines);
                    for (Player onlinePlayer : Bukkit.getOnlinePlayers()) {
                        holo.hideHologram(onlinePlayer);
                        holo.showHologram(onlinePlayer);
                    }
                }
            }
        }
    }
}