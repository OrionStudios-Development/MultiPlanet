package it.orionstudios.listeners;

import it.orionstudios.utils.PluginNameProtector;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;

public final class PluginNameProtectorListener implements Listener {
    @EventHandler
    public void onPluginEnable(PluginEnableEvent event) {
        PluginNameProtector.refreshPluginNames();
    }
    @EventHandler
    public void onPluginDisable(PluginDisableEvent event) {
        PluginNameProtector.refreshPluginNames();
    }
}
