package it.orionstudios.hooks.holograms;

import it.orionstudios.MultiPlanet;
import it.orionstudios.utils.ColorFormatter;
import org.bukkit.Bukkit;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class FancyHologramsHook implements HologramHook {

    private final MultiPlanet plugin;


    private static final char PERCENT_MASK = '\uE000';
    private static final Pattern MP_WRAP_PAT = Pattern.compile("(?i)%multiplanet_translate_(.*?)%");

    public FancyHologramsHook(MultiPlanet plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getPluginName() { return "FancyHolograms"; }

    @Override
    public boolean isAvailable() {
        try {
            return Bukkit.getPluginManager().isPluginEnabled("FancyHolograms");
        } catch (Throwable e) {
            return false;
        }
    }

    @Override
    public void patchAllHolograms() {


        if (!isAvailable()) return;
        if (!plugin.getConfig().getBoolean("translation.holograms-auto-patch", false)) return;
        if (!plugin.getConfig().getBoolean("translation.holograms", true)) return;
        FancyHologramsHelper.patchAll(plugin);
    }

    @Override
    public void patchAllHologramsManual() {
        if (!isAvailable()) return;
        if (!plugin.getConfig().getBoolean("translation.holograms", true)) return;
        FancyHologramsHelper.patchAll(plugin);
    }

    
    @Override
    public boolean patchHologram(String name) {
        if (!isAvailable()) return false;
        if (!plugin.getConfig().getBoolean("translation.holograms", true)) return false;
        return FancyHologramsHelper.patchOne(plugin, name);
    }

    
    @Override
    public void restoreAllHolograms() {
        if (!isAvailable()) return;
        FancyHologramsHelper.restoreAll(plugin);
    }

    
    @Override
    public boolean restoreHologram(String name) {
        if (!isAvailable()) return false;
        return FancyHologramsHelper.restoreOne(plugin, name);
    }

    @Override
    public List<String> listHologramNames() {
        if (!isAvailable()) return List.of();
        return FancyHologramsHelper.listNames();
    }

    private static boolean isPurePlaceholder(String s) {
        return s.startsWith("%") && s.endsWith("%") && s.length() > 2
                && s.indexOf('%', 1) == s.length() - 1;
    }

    private static class FancyHologramsHelper {

        private static Iterable<de.oliver.fancyholograms.api.hologram.Hologram> all() {
            return de.oliver.fancyholograms.api.FancyHologramsPlugin.get().getHologramManager().getHolograms();
        }

        private static List<String> listNames() {
            List<String> names = new ArrayList<>();
            for (de.oliver.fancyholograms.api.hologram.Hologram holo : all()) {
                names.add(holo.getData().getName());
            }
            return names;
        }

        private static de.oliver.fancyholograms.api.hologram.Hologram findByName(String name) {
            for (de.oliver.fancyholograms.api.hologram.Hologram holo : all()) {
                if (holo.getData().getName().equalsIgnoreCase(name)) return holo;
            }
            return null;
        }

        private static void patchAll(MultiPlanet plugin) {
            for (de.oliver.fancyholograms.api.hologram.Hologram holo : all()) {
                patchOneInternal(plugin, holo);
            }
        }

        private static boolean patchOne(MultiPlanet plugin, String name) {
            de.oliver.fancyholograms.api.hologram.Hologram holo = findByName(name);
            if (holo == null) return false;
            patchOneInternal(plugin, holo);
            return true;
        }

        private static void patchOneInternal(MultiPlanet plugin, de.oliver.fancyholograms.api.hologram.Hologram holo) {

            try {
                if (!(holo.getData() instanceof de.oliver.fancyholograms.api.data.TextHologramData textData)) return;

                List<String> newLines = new ArrayList<>();
                boolean modified = false;

                for (String line : textData.getText()) {
                    if (line == null || line.isEmpty()) { newLines.add(line); continue; }
                    if (line.contains("%multiplanet_translate_")) { newLines.add(line); continue; }
                    if (isPurePlaceholder(line.trim())) { newLines.add(line); continue; }

                    String plainText = ColorFormatter.strip(line);


                    if (plainText.isBlank() || !plainText.matches("(?s).*\\p{L}.*")) {
                        newLines.add(line);
                        continue;
                    }

                    plugin.getCache().saveOriginal(it.orionstudios.translations.cache.TranslationCache.Area.HOLOGRAM, "fancy:" + holo.getData().getName() + ":" + newLines.size(), line).exceptionally(error -> { plugin.logDebug("Snapshot Fancy: " + error.getMessage(), "CACHE"); return null; });
                   String encoded = line.replace('%', PERCENT_MASK);
                    String newContent = "%multiplanet_translate_" + encoded + "%";
                    newLines.add(newContent);
                    modified = true;

                    plugin.logDebug("FancyHolo patch: " + holo.getData().getName()
                            + " | " + line + " -> " + newContent, "DEBUG");
                }

                if (modified) {
                    textData.setText(newLines);





                    textData.setTextUpdateInterval(20);
                    holo.queueUpdate();
                }
            } catch (Exception ex) {
                plugin.logDebug("FancyHolo patch failed for a hologram: " + ex.getMessage(), "DEBUG");
            }
        }

        private static void restoreAll(MultiPlanet plugin) {
            for (de.oliver.fancyholograms.api.hologram.Hologram holo : all()) {
                restoreOneInternal(plugin, holo);
            }
        }

        private static boolean restoreOne(MultiPlanet plugin, String name) {
            de.oliver.fancyholograms.api.hologram.Hologram holo = findByName(name);
            if (holo == null) return false;
            restoreOneInternal(plugin, holo);
            return true;
        }

        private static void restoreOneInternal(MultiPlanet plugin, de.oliver.fancyholograms.api.hologram.Hologram holo) {
            try {
                if (!(holo.getData() instanceof de.oliver.fancyholograms.api.data.TextHologramData textData)) return;

                List<String> newLines = new ArrayList<>();
                boolean modified = false;

                for (String line : textData.getText()) {
                    if (line == null || !line.contains("multiplanet_translate_")) { newLines.add(line); continue; }

                    Matcher m = MP_WRAP_PAT.matcher(line);
                    StringBuffer sb = new StringBuffer();
                    boolean changedLine = false;
                    while (m.find()) {
                        changedLine = true;
                        String inner = m.group(1).replace(PERCENT_MASK, '%');
                        m.appendReplacement(sb, Matcher.quoteReplacement(inner));
                    }
                    m.appendTail(sb);
                    newLines.add(sb.toString());
                    if (changedLine) {
                        modified = true;
                        plugin.logDebug("FancyHolo restore: " + holo.getData().getName() + " | " + line + " -> " + sb, "DEBUG");
                    }
                }

                if (modified) {
                    textData.setText(newLines);
                    holo.queueUpdate();
                }
            } catch (Exception ex) {
                plugin.logDebug("FancyHolo restore failed for a hologram: " + ex.getMessage(), "DEBUG");
            }
        }
    }
}