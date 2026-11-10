package it.orionstudios.extensions.api;
import java.util.logging.Logger;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.event.Listener;
import org.bukkit.scheduler.BukkitTask;
public interface ExtensionContext {
    String extensionId();
    Logger logger();
    JavaPlugin hostPlugin();
    LanguageService languages();
    TranslationService translations();
    ProtectionService protection();
    ExtensionEvents events();
    void registerListener(Listener listener);
    void trackTask(BukkitTask task);
}
