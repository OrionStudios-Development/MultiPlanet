
package it.orionstudios.listeners;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetTitleSubtitle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetTitleText;
import it.orionstudios.MultiPlanet;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;

public class TitlesListener implements Listener {
    private final MultiPlanet plugin;
    private final DisplayTranslationSupport translator;
    private PacketListenerAbstract packetListener;

    public TitlesListener(MultiPlanet plugin) {
        this.plugin = plugin;
        this.translator = new DisplayTranslationSupport(plugin, "TITLE");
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
                if (!plugin.getConfig().getBoolean("translation.titles.enabled", plugin.getConfig().getBoolean("translation.titles", true))) return;

                try {
                    if (event.getPacketType() == PacketType.Play.Server.SET_TITLE_TEXT) {
                        WrapperPlayServerSetTitleText packet = new WrapperPlayServerSetTitleText(event);
                        Component original = packet.getTitle();
                        Component translated = translator.translate(original, player);

                        if (translated != null && !translated.equals(original)) {
                            packet.setTitle(translated);
                            event.markForReEncode(true);
                        }
                    } else if (event.getPacketType() == PacketType.Play.Server.SET_TITLE_SUBTITLE) {
                        WrapperPlayServerSetTitleSubtitle packet = new WrapperPlayServerSetTitleSubtitle(event);
                        Component original = packet.getSubtitle();
                        Component translated = translator.translate(original, player);

                        if (translated != null && !translated.equals(original)) {
                            packet.setSubtitle(translated);
                            event.markForReEncode(true);
                        }
                    }
                } catch (Exception e) {
                    plugin.logDebug("TITLE: " + e.getMessage(), "TRANSLATION");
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
