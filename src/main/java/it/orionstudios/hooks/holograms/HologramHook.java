package it.orionstudios.hooks.holograms;

import org.bukkit.entity.Player;

public interface HologramHook {
    String getPluginName();
    boolean isAvailable();
    void patchHolograms(Player player);
}