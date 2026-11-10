package it.orionstudios.hooks.holograms;

import java.util.List;

public interface HologramHook {

    String getPluginName();
    boolean isAvailable();
    void patchAllHolograms();

    void patchAllHologramsManual();

    boolean patchHologram(String name);
    void restoreAllHolograms();
    boolean restoreHologram(String name);
    List<String> listHologramNames();
}