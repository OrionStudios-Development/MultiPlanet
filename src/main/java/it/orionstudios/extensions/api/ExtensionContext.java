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
    /** Persistent storage isolated by extension ID; backed by the EXTENSIONS SQL table (or Redis keyspace). */
    ExtensionCache cache();
    /** Shared ordered asset pipeline, suitable for resource-pack and UI transformations. */
    AssetService assets();
    ProtectionService protection();
    ExtensionEvents events();
    void registerListener(Listener listener);
    void trackTask(BukkitTask task);
    /** Register an AutoCloseable resource so it is closed on extension unload. */
    void trackResource(AutoCloseable resource);
}
