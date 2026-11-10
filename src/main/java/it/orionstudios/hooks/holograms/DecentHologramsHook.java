package it.orionstudios.hooks.holograms;

import eu.decentsoftware.holograms.api.holograms.Hologram;
import eu.decentsoftware.holograms.api.holograms.HologramLine;
import eu.decentsoftware.holograms.api.holograms.HologramManager;
import it.orionstudios.MultiPlanet;
import it.orionstudios.utils.ColorFormatter;
import org.bukkit.Bukkit;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class DecentHologramsHook implements HologramHook {

    private final MultiPlanet plugin;
    private final HologramManager hologramManager;
    private static final char PERCENT_MASK = '\uE000';
    private static final Pattern MP_WRAP_PAT = Pattern.compile("(?i)%multiplanet_translate_(.*?)%");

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
    public void patchAllHolograms() {






        if (!plugin.getConfig().getBoolean("translation.holograms-auto-patch", false)) return;
        if (!plugin.getConfig().getBoolean("translation.holograms", true)) return;
        for (Hologram holo : hologramManager.getHolograms()) {
            patchOne(holo);
        }
    }

    @Override
    public void patchAllHologramsManual() {
        if (!plugin.getConfig().getBoolean("translation.holograms", true)) return;
        for (Hologram holo : hologramManager.getHolograms()) {
            patchOne(holo);
        }
    }

    
    @Override
    public boolean patchHologram(String name) {
        if (!plugin.getConfig().getBoolean("translation.holograms", true)) return false;
        Hologram holo = findByName(name);
        if (holo == null) return false;
        patchOne(holo);
        return true;
    }

    
    @Override
    public void restoreAllHolograms() {
        for (Hologram holo : hologramManager.getHolograms()) {
            restoreOne(holo);
        }
    }

    
    @Override
    public boolean restoreHologram(String name) {
        Hologram holo = findByName(name);
        if (holo == null) return false;
        restoreOne(holo);
        return true;
    }

    @Override
    public List<String> listHologramNames() {
        List<String> names = new ArrayList<>();
        for (Hologram holo : hologramManager.getHolograms()) names.add(holo.getName());
        return names;
    }

    private Hologram findByName(String name) {
        for (Hologram holo : hologramManager.getHolograms()) {
            if (holo.getName().equalsIgnoreCase(name)) return holo;
        }
        return null;
    }

    private void patchOne(Hologram holo) {

        try {
            for (int p = 0; p < holo.getPages().size(); p++) {
                for (int l = 0; l < holo.getPage(p).getLines().size(); l++) {
                    HologramLine line = holo.getPage(p).getLine(l);
                    String raw = line.getContent();

                    if (raw == null || raw.isEmpty()) continue;
                    if (raw.contains("%multiplanet_translate_")) continue;
                    if (isPurePlaceholder(raw.trim())) continue;

                    String plainText = ColorFormatter.strip(raw);


                    if (plainText.isBlank() || !plainText.matches("(?s).*\\p{L}.*")) continue;

                    plugin.getCache().saveOriginal(it.orionstudios.translations.cache.TranslationCache.Area.HOLOGRAM, "decent:" + holo.getName() + ":" + p + ":" + l, raw).exceptionally(error -> { plugin.logDebug("Snapshot Decent: " + error.getMessage(), "CACHE"); return null; });
                   String encoded = raw.replace('%', PERCENT_MASK);
                    String newContent = "%multiplanet_translate_" + encoded + "%";

                    eu.decentsoftware.holograms.api.DHAPI.setHologramLine(holo, p, l, newContent);
                    plugin.logDebug("DecentHolo patch: " + holo.getName()
                            + " | " + raw + " -> " + newContent, "DEBUG");
                }
            }
            holo.updateAll();
        } catch (Exception ex) {
            plugin.logDebug("DecentHolo patch failed for hologram '" + holo.getName() + "': " + ex.getMessage(), "DEBUG");
        }
    }

    private void restoreOne(Hologram holo) {
        try {
            boolean any = false;
            for (int p = 0; p < holo.getPages().size(); p++) {
                for (int l = 0; l < holo.getPage(p).getLines().size(); l++) {
                    HologramLine line = holo.getPage(p).getLine(l);
                    String raw = line.getContent();
                    if (raw == null || !raw.contains("multiplanet_translate_")) continue;

                    Matcher m = MP_WRAP_PAT.matcher(raw);
                    StringBuffer sb = new StringBuffer();
                    boolean changedLine = false;
                    while (m.find()) {
                        changedLine = true;
                        String inner = m.group(1).replace(PERCENT_MASK, '%');
                        m.appendReplacement(sb, Matcher.quoteReplacement(inner));
                    }
                    m.appendTail(sb);
                    if (changedLine) {
                        eu.decentsoftware.holograms.api.DHAPI.setHologramLine(holo, p, l, sb.toString());
                        any = true;
                        plugin.logDebug("DecentHolo restore: " + holo.getName() + " | " + raw + " -> " + sb, "DEBUG");
                    }
                }
            }
            if (any) holo.updateAll();
        } catch (Exception ex) {
            plugin.logDebug("DecentHolo restore failed for hologram '" + holo.getName() + "': " + ex.getMessage(), "DEBUG");
        }
    }

    private static boolean isPurePlaceholder(String s) {
        return s.startsWith("%") && s.endsWith("%") && s.length() > 2
                && s.indexOf('%', 1) == s.length() - 1;
    }
}