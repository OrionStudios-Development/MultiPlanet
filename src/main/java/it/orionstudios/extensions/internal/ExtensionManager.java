package it.orionstudios.extensions.internal;

import it.orionstudios.MultiPlanet;
import it.orionstudios.extensions.api.*;
import it.orionstudios.extensions.api.events.LanguageChangeEvent;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.scheduler.BukkitTask;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import it.orionstudios.utils.MpError;
import it.orionstudios.utils.PluginNameProtector;

/** Loader per estensioni fidate. Le estensioni condividono i permessi del server. */
public final class ExtensionManager {
    public static final String API_VERSION = "1";
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{1,63}");
    private final MultiPlanet plugin;
    private final LinkedHashMap<String, Loaded> loaded = new LinkedHashMap<>();
    private final Map<String, Candidate> candidates = new LinkedHashMap<>();
    private final Set<String> failed = new HashSet<>();
    private final Map<String, Integer> protectedTerms = new HashMap<>();
    private final CopyOnWriteArrayList<Consumer<LanguageChangeEvent>> languageListeners = new CopyOnWriteArrayList<>();
    private record Candidate(File jar, ExtensionDescriptor descriptor) {}
    private record Loaded(MultiPlanetExtension instance, URLClassLoader loader, Context context) {}
    private final Map<String, CachedDescriptor> descriptorCache = new HashMap<>();
    private record CachedDescriptor(
            long lastModified,
            long fileSize,
            ExtensionDescriptor descriptor
    ) {}
    public ExtensionManager(MultiPlanet plugin) { this.plugin = Objects.requireNonNull(plugin); }

    public void loadAll() {
        scanExtensions();

        for (String id : List.copyOf(candidates.keySet())) {
            load(id, new HashSet<>());
        }
    }

    public int scanExtensions() {
        File dir = new File(plugin.getDataFolder(), "extensions");

        if (!dir.exists() && !dir.mkdirs()) {
            MpError.EXT_ERR_FOLDER.warn(plugin.getLogger(), "unable to create the extensions folder");
            return candidates.size();
        }

        File[] jars = dir.listFiles((d, name) ->
                name.toLowerCase(Locale.ROOT).endsWith(".jar")
        );

        if (jars == null) return candidates.size();

        Arrays.sort(jars, Comparator.comparing(File::getName));

        Map<String, Candidate> discovered = new LinkedHashMap<>();
        Set<String> presentPaths = new HashSet<>();

        for (File jar : jars) {
            if (java.nio.file.Files.isSymbolicLink(jar.toPath())) {
                continue;
            }

            try {
                String path = jar.getCanonicalPath();
                presentPaths.add(path);

                long modified = jar.lastModified();
                long size = jar.length();

                CachedDescriptor cached = descriptorCache.get(path);
                ExtensionDescriptor descriptor;

                if (cached != null
                        && cached.lastModified() == modified
                        && cached.fileSize() == size) {

                    descriptor = cached.descriptor();

                } else {
                    descriptor = readDescriptor(jar);

                    descriptorCache.put(path, new CachedDescriptor(
                            modified,
                            size,
                            descriptor
                    ));
                }

                if (!ID.matcher(descriptor.id()).matches()
                        || descriptor.main().isBlank()
                        || descriptor.name().isBlank()
                        || descriptor.version().isBlank()) {
                    throw new IllegalArgumentException(MpError.EXT_ERR_DESCRIPTOR.format("invalid descriptor"));
                }

                if (!API_VERSION.equals(descriptor.apiVersion())) {
                    throw new IllegalArgumentException(
                            MpError.EXT_ERR_API.format("unsupported API version " + descriptor.apiVersion())
                    );
                }

                Candidate previous = discovered.putIfAbsent(
                        descriptor.id(),
                        new Candidate(jar, descriptor)
                );

                if (previous != null) {
                    MpError.EXT_ERR_DUPLICATE.warn(plugin.getLogger(),
                            "duplicated id '" + descriptor.id()
                                    + "' nel file " + jar.getName()
                    );
                }

            } catch (Exception e) {
                MpError.EXT_ERR_READ.warn(plugin.getLogger(),
                        "unable to read " + jar.getName() + ": " + e.getMessage());
            }
        }

        // Elimina dalla cache i file che non esistono più.
        descriptorCache.keySet().removeIf(path -> !presentPaths.contains(path));

        // Mantiene temporaneamente i descrittori delle Extensions ancora caricate,
        // anche se il relativo JAR è stato rimosso dalla cartella.
        for (String loadedId : loaded.keySet()) {
            if (!discovered.containsKey(loadedId)) {
                Candidate previous = candidates.get(loadedId);
                if (previous != null) {
                    discovered.put(loadedId, previous);
                }
            }
        }

        // Se un descrittore è cambiato, consente un nuovo tentativo di caricamento.
        for (Map.Entry<String, Candidate> entry : discovered.entrySet()) {
            Candidate previous = candidates.get(entry.getKey());

            if (previous == null
                    || !previous.descriptor().equals(entry.getValue().descriptor())
                    || !previous.jar().equals(entry.getValue().jar())) {
                failed.remove(entry.getKey());
            }
        }

        candidates.clear();
        candidates.putAll(discovered);

        return candidates.size();
    }

    private ExtensionDescriptor readDescriptor(File jar) throws IOException {
        try (java.util.jar.JarFile archive = new java.util.jar.JarFile(jar)) {
            var entry = archive.getJarEntry("extension.yml");

            if (entry == null) {
                throw new IllegalArgumentException("extension.yml mancante.");
            }

            try (var input = archive.getInputStream(entry);
                 var reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {

                YamlConfiguration yml = YamlConfiguration.loadConfiguration(reader);

                return new ExtensionDescriptor(
                        yml.getString("id", ""),
                        yml.getString("name", ""),
                        yml.getString("version", ""),
                        yml.getString("api-version", ""),
                        yml.getString("main", ""),
                        List.copyOf(yml.getStringList("dependencies"))
                );
            }
        }
    }

    private boolean load(String id, Set<String> visiting) {
        if (loaded.containsKey(id)) return true;
        if (failed.contains(id)) return false;
        Candidate c = candidates.get(id);
        if (c == null) return false;
        if (!visiting.add(id)) { failed.add(id); plugin.getLogger().warning("Circular extension dependency: " + id); return false; }
        for (String dep : c.descriptor().dependencies()) {
            if (!load(dep, visiting)) {
                failed.add(id); visiting.remove(id);
                plugin.getLogger().warning("Cannot load " + id + ": missing dependency " + dep);
                return false;
            }
        }
        visiting.remove(id);
        URLClassLoader loader = null;
        Context ctx = new Context(id);
        try {
            loader = new URLClassLoader(new URL[]{c.jar().toURI().toURL()}, plugin.getClass().getClassLoader());
            Class<?> type = Class.forName(c.descriptor().main(), true, loader);
            if (!MultiPlanetExtension.class.isAssignableFrom(type)) throw new IllegalArgumentException("Invalid extension main class");
            MultiPlanetExtension instance = (MultiPlanetExtension) type.getDeclaredConstructor().newInstance();
            instance.onEnable(ctx);
            loaded.put(id, new Loaded(instance, loader, ctx));
            plugin.getLogger().info("Enabled extension " + c.descriptor().name() + " v" + c.descriptor().version());
            return true;
        } catch (Throwable e) {
            failed.add(id);
            plugin.getLogger().severe("Failed to load extension " + id + ": " + e);
            ctx.cleanup();
            if (loader != null) try { loader.close(); } catch (IOException ignored) {}
            return false;
        }
    }

    public Set<String> getLoadedIds() { return Collections.unmodifiableSet(new LinkedHashSet<>(loaded.keySet())); }

    /** Call AFTER a successful language update, on the server thread. */
    public void notifyLanguageChanged(UUID playerId, String oldLang, String newLang) {
        if (Objects.equals(oldLang, newLang)) return;
        LanguageChangeEvent event = new LanguageChangeEvent(playerId, oldLang, newLang);
        Runnable deliver = () -> {
            for (Consumer<LanguageChangeEvent> listener : languageListeners) {
                try { listener.accept(event); }
                catch (Throwable t) { plugin.getLogger().warning("Language change listener failed: " + t); }
            }
        };
        if (Bukkit.isPrimaryThread()) deliver.run();
        else Bukkit.getScheduler().runTask(plugin, deliver);
    }

    public void shutdown() {
        List<String> ids = new ArrayList<>(loaded.keySet());
        Collections.reverse(ids);

        for (String id : ids) {
            unloadExtension(id);
        }

        candidates.clear();
        failed.clear();
        languageListeners.clear();

        synchronized (protectedTerms) {
            protectedTerms.clear();
            PluginNameProtector.setExtraProtectedNames(Set.of());
        }

        refreshProtection();
    }

    private void refreshProtection() {
        synchronized (protectedTerms) {
            it.orionstudios.utils.PluginNameProtector.setExtraProtectedNames(Set.copyOf(protectedTerms.keySet()));
        }
    }

    private final class Context implements ExtensionContext {
        private final String id;
        private final List<Listener> listeners = new ArrayList<>();
        private final List<BukkitTask> tasks = new ArrayList<>();
        private final List<AutoCloseable> subscriptions = new ArrayList<>();
        private final Set<String> ownedTerms = new LinkedHashSet<>();
        private boolean active = true;
        private Context(String id) { this.id = id; }
        private void checkActive() { if (!active) throw new IllegalStateException("Extension context disabled"); }
        public String extensionId() { return id; }
        public Logger logger() { return plugin.getLogger(); }
        public org.bukkit.plugin.java.JavaPlugin hostPlugin() { return plugin; }
        public LanguageService languages() {
            return new LanguageService() {
                public String getLanguage(UUID uuid) { checkActive(); return plugin.getDatabaseManager().getPlayerLanguage(uuid); }
                public void setLanguage(UUID uuid, String lang) {
                    checkActive();
                    if (uuid == null || lang == null || !plugin.getLanguages().isSupported(lang))
                        throw new IllegalArgumentException("Unsupported language");
                    plugin.getDatabaseManager().updatePlayerLanguage(uuid, lang);
                    // DatabaseManager emits the event after a successful update.
                }
            };
        }
        public TranslationService translations() {
            return new TranslationService() {
                public java.util.concurrent.CompletableFuture<String> translate(String src, String dst, String text) {
                    checkActive();
                    return plugin.getTranslationEngine().translateAsync(src, dst, text);
                }
                public java.util.concurrent.CompletableFuture<String> translateForPlayer(UUID uuid, String src, String text) {
                    checkActive();
                    return plugin.getTranslationEngine().translateWithContext(src,
                        plugin.getDatabaseManager().getPlayerLanguage(uuid), text, uuid, null, false);
                }
            };
        }
        public ProtectionService protection() {
            return new ProtectionService() {
                public void registerTerms(Set<String> terms) {
                    checkActive();
                    synchronized (protectedTerms) {
                        for (String term : terms) if (term != null && !term.isBlank() && ownedTerms.add(term))
                            protectedTerms.merge(term, 1, Integer::sum);
                        PluginNameProtector.setExtraProtectedNames(Set.copyOf(protectedTerms.keySet()));
                    }
                    refreshProtection();
                }
                public void unregisterTerms(Set<String> terms) {
                    checkActive();
                    synchronized (protectedTerms) {
                        for (String term : terms) if (ownedTerms.remove(term))
                            protectedTerms.computeIfPresent(term, (k, n) -> n <= 1 ? null : n - 1);
                        PluginNameProtector.setExtraProtectedNames(Set.copyOf(protectedTerms.keySet()));
                    }
                    refreshProtection();
                }
                public Set<String> registeredTerms() {
                    synchronized (protectedTerms) { return Set.copyOf(protectedTerms.keySet()); }
                }
            };
        }
        public ExtensionEvents events() {
            return listener -> {
                checkActive();
                languageListeners.add(Objects.requireNonNull(listener));
                AutoCloseable close = () -> languageListeners.remove(listener);
                subscriptions.add(close);
                return close;
            };
        }
        public void registerListener(Listener listener) {
            checkActive();
            Bukkit.getPluginManager().registerEvents(listener, plugin);
            listeners.add(listener);
        }
        public void trackTask(BukkitTask task) { checkActive(); tasks.add(Objects.requireNonNull(task)); }
        private void cleanup() {
            active = false;
            for (AutoCloseable close : subscriptions) try { close.close(); } catch (Exception ignored) {}
            for (Listener listener : listeners) HandlerList.unregisterAll(listener);
            for (BukkitTask task : tasks) task.cancel();
            synchronized (protectedTerms) {
                for (String term : ownedTerms)
                    protectedTerms.computeIfPresent(term, (k, n) -> n <= 1 ? null : n - 1);
                ownedTerms.clear();
                PluginNameProtector.setExtraProtectedNames(Set.copyOf(protectedTerms.keySet()));
            }
            refreshProtection();
            subscriptions.clear(); listeners.clear(); tasks.clear();
        }
    }
    public record ExtensionInfo(
            String id,
            String name,
            String version,
            String apiVersion,
            String main,
            List<String> dependencies,
            boolean enabled,
            boolean failed
    ) {}

    public List<ExtensionInfo> getExtensionInfos() {
        List<ExtensionInfo> result = new ArrayList<>();

        for (Map.Entry<String, Candidate> entry : candidates.entrySet()) {
            String id = entry.getKey();
            ExtensionDescriptor d = entry.getValue().descriptor();

            result.add(new ExtensionInfo(
                    id,
                    d.name(),
                    d.version(),
                    d.apiVersion(),
                    d.main(),
                    d.dependencies(),
                    loaded.containsKey(id),
                    failed.contains(id)
            ));
        }

        return Collections.unmodifiableList(result);
    }

    public ExtensionInfo getExtensionInfo(String id) {
        if (id == null) return null;

        String normalized = id.toLowerCase(Locale.ROOT);
        Candidate candidate = candidates.get(normalized);

        if (candidate == null) return null;

        ExtensionDescriptor d = candidate.descriptor();

        return new ExtensionInfo(
                normalized,
                d.name(),
                d.version(),
                d.apiVersion(),
                d.main(),
                d.dependencies(),
                loaded.containsKey(normalized),
                failed.contains(normalized)
        );
    }

    public Set<String> getExtensionIds() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(candidates.keySet()));
    }

    public boolean enableExtension(String id) {
        if (id == null) return false;

        id = id.toLowerCase(Locale.ROOT);

        scanExtensions();

        if (!candidates.containsKey(id)) return false;
        if (loaded.containsKey(id)) return true;

        failed.remove(id);

        return load(id, new HashSet<>());
    }

    public boolean disableExtension(String id) {
        if (id == null) return false;

        id = id.toLowerCase(Locale.ROOT);

        if (!loaded.containsKey(id)) return false;

        // Non consentire di disabilitare una dipendenza ancora utilizzata.
        for (Map.Entry<String, Candidate> entry : candidates.entrySet()) {
            String otherId = entry.getKey();

            if (otherId.equals(id) || !loaded.containsKey(otherId)) continue;

            String finalId = id;
            if (entry.getValue().descriptor().dependencies().stream()
                    .anyMatch(dep -> dep.equalsIgnoreCase(finalId))) {
                return false;
            }
        }

        return unloadExtension(id);
    }

    public boolean reloadExtension(String id) {
        if (id == null) return false;

        id = id.toLowerCase(Locale.ROOT);

        boolean wasEnabled = loaded.containsKey(id);

        if (wasEnabled && !disableExtension(id)) {
            return false;
        }


        scanExtensions();

        if (!candidates.containsKey(id)) {
            return false;
        }

        failed.remove(id);

        if (!wasEnabled) return true;

        return load(id, new HashSet<>());
    }

    private boolean unloadExtension(String id) {
        Loaded item = loaded.remove(id);

        if (item == null) return false;

        boolean success = true;

        try {
            item.instance().onDisable();
        } catch (Throwable e) {
            success = false;
            MpError.EXT_ERR_SHUTDOWN.warn(plugin.getLogger(),
                    "error disabling extension " + id + ": " + e);
        }

        try {
            item.context().cleanup();
        } catch (Throwable e) {
            success = false;
            MpError.EXT_ERR_SHUTDOWN.warn(plugin.getLogger(),
                    "error cleaning extension " + id + ": " + e);
        }

        try {
            item.loader().close();
        } catch (IOException e) {
            success = false;
            MpError.EXT_ERR_SHUTDOWN.warn(plugin.getLogger(),
                    "error closing the classloader for " + id + ": " + e.getMessage());
        }

        return success;
    }
}
