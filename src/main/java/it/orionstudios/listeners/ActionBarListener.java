
package it.orionstudios.listeners;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerActionBar;
import it.orionstudios.MultiPlanet;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;

public class ActionBarListener implements Listener {
    private final MultiPlanet plugin;
    private final DisplayTranslationSupport translator;
    private PacketListenerAbstract packetListener;

    public ActionBarListener(MultiPlanet plugin) {
        this.plugin = plugin;
        this.translator = new DisplayTranslationSupport(plugin, "ACTIONBAR");
        register();
    }

    public void clearCache() {
        translator.clearCache();
    }

    private void register() {
        packetListener = new PacketListenerAbstract(PacketListenerPriority.HIGHEST) {
            @Override
            public void onPacketSend(PacketSendEvent event) {
                if (!(event.getPlayer() instanceof Player player) || !player.isOnline()) return;
                if (!plugin.getConfig().getBoolean("translation.actionbar.enabled", plugin.getConfig().getBoolean("translation.actionbar", true))) return;

                try {
                    if (event.getPacketType() != PacketType.Play.Server.ACTION_BAR) return;

                    WrapperPlayServerActionBar packet = new WrapperPlayServerActionBar(event);
                    Component original = packet.getActionBarText();
                    Component translated = translator.translate(original, player);

                    if (translated != null && !translated.equals(original)) {
                        packet.setActionBarText(translated);
                        event.markForReEncode(true);
                    }
                } catch (Exception e) {
                    plugin.logDebug("ACTIONBAR: " + e.getMessage(), "TRANSLATION");
                }
            }
        };

        PacketEvents.getAPI().getEventManager().registerListener(packetListener);
    }

    public void shutdown() {
        if (packetListener != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
            packetListener = null;
        }
        translator.clearCache();
    }
}
