package it.orionstudios.utils;

import org.bukkit.Material;
import java.util.EnumSet;
import java.util.Set;

public class VanillaItems {

    private static final Set<Material> IGNORED_MATERIALS = EnumSet.noneOf(Material.class);

    static {
        for (Material material : Material.values()) {
            if (material.isAir() || material.name().startsWith("LEGACY_")) continue;
            if (!material.isItem()) continue;

            IGNORED_MATERIALS.add(material);
        }
    }
    public static boolean isIgnored(Material material) {
        if (material == null) return false;
        return IGNORED_MATERIALS.contains(material);
    }
}