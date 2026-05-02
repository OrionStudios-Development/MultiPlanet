package it.orionstudios.hooks.holograms;

import de.oliver.fancyholograms.api.FancyHologramsPlugin;
import de.oliver.fancyholograms.api.hologram.Hologram;
import de.oliver.fancyholograms.api.data.TextHologramData;
import it.orionstudios.MultiPlanet;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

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
        String lang = plugin.getDatabaseManager().getPlayerLanguage(player.getUniqueId());

        for (Hologram holo : FancyHologramsPlugin.get().getHologramManager().getHolograms()) {

            // FancyHolograms separa i dati (Data) dalla logica dell'entità
            if (holo.getData() instanceof TextHologramData textData) {
                List<String> lines = textData.getText();
                boolean changed = false;

                // Creiamo una nuova lista per le linee tradotte
                java.util.List<String> translatedLines = new java.util.ArrayList<>();

                for (String line : lines) {
                    if (line == null || line.isEmpty()) {
                        translatedLines.add(line);
                        continue;
                    }
                    String lineToTranslate = line;
                    java.util.concurrent.CompletableFuture<String> future =
                            plugin.getTranslationEngine().translate("auto", lang, lineToTranslate);

                    if (future.isDone()) {
                        String translated = future.join();
                        if (translated != null && !translated.equalsIgnoreCase(lineToTranslate)) {
                            translatedLines.add(translated);
                            changed = true;
                        } else {
                            translatedLines.add(lineToTranslate);
                        }
                    } else {
                        translatedLines.add(lineToTranslate);
                    }
                }

                if (changed) {
                    holo.showHologram(player);
                    holo.refreshHologram(player);
                }
            }
        }
    }
}