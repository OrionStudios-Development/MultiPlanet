package it.orionstudios.extensions.internal;

import it.orionstudios.MultiPlanet;
import it.orionstudios.extensions.api.*;
import it.orionstudios.extensions.api.events.*;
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
import it.orionstudios.utils.PluginNameProtector;

public final class ExtensionManager {
    public static final String API_VERSION = "1";
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{1,63}");
    private final MultiPlanet plugin;
    private final LinkedHashMap<String, Loaded> loaded = new LinkedHashMap<>();
    private final Map<String, Candidate> candidates = new LinkedHashMap<>();
    private final Set<String> failed = new HashSet<>();
    private final Map<String, Integer> protectedTerms = new HashMap<>();
    private final Map<Class<?>, CopyOnWriteArrayList<Consumer<?>>> eventListeners = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, CopyOnWriteArrayList<Consumer<Map<String, String>>>> topicListeners = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, LanguageDefinition> languages = new LinkedHashMap<>();
    private final Map<String, Set<String>> extensionLanguages = new HashMap<>();
    private final Map<String, CopyOnWriteArrayList<RegisteredAssetProcessor>> assetProcessors = new java.util.concurrent.ConcurrentHashMap<>();
    private record RegisteredAssetProcessor(String owner, int priority, AssetProcessor processor) {}
    private static final Set<String> BUILTIN_LANGUAGES = Set.of("it", "en", "es");
    private record Candidate(File jar, ExtensionDescriptor descriptor) {}
    private record Loaded(MultiPlanetExtension instance, URLClassLoader loader, Context context) {}
    private final Map<String, CachedDescriptor> descriptorCache = new HashMap<>();
    private record CachedDescriptor(
            long lastModified,
            long fileSize,
            ExtensionDescriptor descriptor
    ) {}
    public ExtensionManager(MultiPlanet plugin) {
        this.plugin = Objects.requireNonNull(plugin);
        languages.put("it", new LanguageDefinition("it", "Italian", "Italiano"));
        languages.put("en", new LanguageDefinition("en", "English", "English"));
        languages.put("es", new LanguageDefinition("es", "Spanish", "Español"));
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @org.bukkit.event.EventHandler public void onPack(org.bukkit.event.player.PlayerResourcePackStatusEvent e) { publish(new it.orionstudios.extensions.api.events.PlayerResourcePackStatusEvent(e.getPlayer().getUniqueId(), e.getPlayer().getName(), e.getStatus().name())); }}, plugin);
    }

    public synchronized boolean isLanguageRegistered(String code) { return code != null && languages.containsKey(code.toLowerCase(Locale.ROOT)); }
    public synchronized Optional<LanguageDefinition> getLanguageDefinition(String code) { return code == null ? Optional.empty() : Optional.ofNullable(languages.get(code.toLowerCase(Locale.ROOT))); }
    public synchronized List<LanguageDefinition> getRegisteredLanguages() { return List.copyOf(languages.values()); }
    private synchronized void registerLanguage(String owner, LanguageDefinition language) {
        String code = language.code().toLowerCase(Locale.ROOT);
        LanguageDefinition existing = languages.get(code);
        if (existing != null && !extensionLanguages.getOrDefault(owner, Set.of()).contains(code)) throw new IllegalArgumentException("Language already registered: " + code);
        languages.put(code, language);
        extensionLanguages.computeIfAbsent(owner, k -> new LinkedHashSet<>()).add(code);
    }
    private synchronized void unregisterLanguage(String owner, String code) {
        if (code == null) return;
        code = code.toLowerCase(Locale.ROOT);
        if (BUILTIN_LANGUAGES.contains(code)) return;
        Set<String> owned = extensionLanguages.get(owner);
        if (owned != null && owned.remove(code)) languages.remove(code);
    }
    private <E extends MultiPlanetEvent> AutoCloseable subscribe(Class<E> type, Consumer<E> listener) {
        Objects.requireNonNull(type); Objects.requireNonNull(listener);
        eventListeners.computeIfAbsent(type, k -> new CopyOnWriteArrayList<>()).add(listener);
        return () -> { var list = eventListeners.get(type); if (list != null) list.remove(listener); };
    }
    private AutoCloseable subscribeTopic(String topic, Consumer<Map<String, String>> listener) {
        if (topic == null || !topic.matches("[a-zA-Z0-9_.:-]{1,128}")) throw new IllegalArgumentException("Invalid event topic");
        topicListeners.computeIfAbsent(topic, k -> new CopyOnWriteArrayList<>()).add(Objects.requireNonNull(listener));
        return () -> { var list = topicListeners.get(topic); if (list != null) list.remove(listener); };
    }
    public void publishTopic(String topic, Map<String, String> payload) {
        if (topic == null || !topic.matches("[a-zA-Z0-9_.:-]{1,128}")) throw new IllegalArgumentException("Invalid event topic");
        Map<String, String> safePayload = payload == null ? Map.of() : Map.copyOf(payload);
        Runnable task = () -> { for (Consumer<Map<String, String>> listener : topicListeners.getOrDefault(topic, new CopyOnWriteArrayList<>())) try { listener.accept(safePayload); } catch (Throwable t) { plugin.getLogger().warning("Extension topic listener failed: " + t); } };
        if (Bukkit.isPrimaryThread()) task.run(); else Bukkit.getScheduler().runTask(plugin, task);
    }
    @SuppressWarnings("unchecked") public <E extends MultiPlanetEvent> void publish(E event) {
        if (event == null) return;
        Runnable task = () -> { for (var entry : eventListeners.entrySet()) if (entry.getKey().isInstance(event)) for (Consumer<?> raw : entry.getValue()) try { ((Consumer<E>) raw).accept(event); } catch (Throwable t) { plugin.getLogger().warning("Extension event listener failed: " + t); } };
        if (Bukkit.isPrimaryThread()) task.run(); else Bukkit.getScheduler().runTask(plugin, task);
    }

    public void loadAll() {
        scanExtensions();

        for (String id : List.copyOf(candidates.keySet())) {
            load(id, new HashSet<>());
        }
        publish(new ServerReadyEvent(System.currentTimeMillis()));
    }

    public int scanExtensions() {
        File dir = new File(plugin.getDataFolder(), "extensions");

        if (!dir.exists() && !dir.mkdirs()) {
            plugin.getLogger().warning("Error MP-200: Please open a ticket on our discord. discord.orionstudios.it");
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
                    throw new IllegalArgumentException("Error MP-201.1:Descriptor not valid");
                }

                if (!API_VERSION.equals(descriptor.apiVersion())) {
                    throw new IllegalArgumentException(
                            "Error 201.2: API Version not supported " + descriptor.apiVersion()
                    );
                }

                Candidate previous = discovered.putIfAbsent(
                        descriptor.id(),
                        new Candidate(jar, descriptor)
                );

                if (previous != null) {
                    plugin.getLogger().warning(
                            "ID Duplicated '" + descriptor.id()
                                    + "' in file " + jar.getName()
                    );
                }

            } catch (Exception e) {
                plugin.getLogger().warning(
                        "Error MP-201.4: Error while reading " + jar.getName() + ": " + e.getMessage()
                );
            }
        }

        descriptorCache.keySet().removeIf(path -> !presentPaths.contains(path));
        for (String loadedId : loaded.keySet()) {
            if (!discovered.containsKey(loadedId)) {
                Candidate previous = candidates.get(loadedId);
                if (previous != null) {
                    discovered.put(loadedId, previous);
                }
            }
        }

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
                throw new IllegalArgumentException("Error MP-202:extension.yml missing.");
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
            publish(new ExtensionEnableEvent(id));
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

    private java.util.concurrent.CompletableFuture<byte[]> processAssetPipeline(String assetType, String resourceName, byte[] input) {
        if (assetType == null || input == null) return java.util.concurrent.CompletableFuture.failedFuture(new IllegalArgumentException("assetType and input are required"));
        byte[] initial = input.clone();
        var processors = new ArrayList<>(assetProcessors.getOrDefault(assetType, new CopyOnWriteArrayList<>()));
        var future = java.util.concurrent.CompletableFuture.completedFuture(initial);
        for (RegisteredAssetProcessor entry : processors) {
            future = future.thenCompose(current -> {
                try {
                    var result = entry.processor().process(new AssetContext(entry.owner(), assetType, resourceName == null ? "" : resourceName), current.clone());
                    if (result == null) return java.util.concurrent.CompletableFuture.completedFuture(current);
                    return result.handle((next, error) -> {
                        if (error != null) { plugin.getLogger().warning("Asset processor failed [" + entry.owner() + "/" + assetType + "]: " + error.getMessage()); return current; }
                        return next == null ? current : next;
                    });
                } catch (Throwable error) {
                    plugin.getLogger().warning("Asset processor failed [" + entry.owner() + "/" + assetType + "]: " + error.getMessage());
                    return java.util.concurrent.CompletableFuture.completedFuture(current);
                }
            });
        }
        return future.thenApply(result -> result.clone());
    }

    public Set<String> getLoadedIds() { return Collections.unmodifiableSet(new LinkedHashSet<>(loaded.keySet())); }

    public void notifyLanguageChanged(UUID playerId, String oldLang, String newLang) {
        if (!Objects.equals(oldLang, newLang)) publish(new LanguageChangeEvent(playerId, oldLang, newLang));
    }

    public void shutdown() {
        publish(new ServerShutdownEvent(System.currentTimeMillis()));
        List<String> ids = new ArrayList<>(loaded.keySet());
        Collections.reverse(ids);

        for (String id : ids) {
            unloadExtension(id);
        }

        candidates.clear();
        failed.clear();
        eventListeners.clear();
        topicListeners.clear();
        assetProcessors.clear();
        languages.keySet().removeIf(k -> !BUILTIN_LANGUAGES.contains(k));
        extensionLanguages.clear();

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
        private final List<AutoCloseable> resources = new ArrayList<>();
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
                    if (uuid == null || lang == null || !ExtensionManager.this.isLanguageRegistered(lang))
                        throw new IllegalArgumentException("Unsupported language: " + lang);
                    plugin.getDatabaseManager().updatePlayerLanguage(uuid, lang);
                }
                public void registerLanguage(LanguageDefinition definition) { checkActive(); ExtensionManager.this.registerLanguage(id, Objects.requireNonNull(definition)); }
                public void unregisterLanguage(String code) { checkActive(); ExtensionManager.this.unregisterLanguage(id, code); }
                public Optional<LanguageDefinition> getLanguageDefinition(String code) { checkActive(); return ExtensionManager.this.getLanguageDefinition(code); }
                public Collection<LanguageDefinition> getRegisteredLanguages() { checkActive(); return ExtensionManager.this.getRegisteredLanguages(); }
                public boolean isLanguageRegistered(String code) { checkActive(); return ExtensionManager.this.isLanguageRegistered(code); }
            };
        }
        public ExtensionCache cache() {
            return new ExtensionCache() {
                public String get(String key) { checkActive(); String value = plugin.getDatabaseManager().getExtensionCache(id, key); publish(new ExtensionCacheAccessEvent(id, "GET", key, value != null)); return value; }
                public void put(String key, String value) { put(key, value, 0); }
                public void put(String key, String value, long ttlSeconds) { checkActive(); plugin.getDatabaseManager().putExtensionCache(id, key, value, ttlSeconds); publish(new ExtensionCacheAccessEvent(id, "PUT", key, true)); }
                public boolean remove(String key) { checkActive(); boolean removed = plugin.getDatabaseManager().removeExtensionCache(id, key); publish(new ExtensionCacheAccessEvent(id, "REMOVE", key, removed)); return removed; }
                public void clear() { checkActive(); plugin.getDatabaseManager().clearExtensionCache(id); publish(new ExtensionCacheAccessEvent(id, "CLEAR", "*", true)); }
                public Set<String> keys() { checkActive(); return plugin.getDatabaseManager().getExtensionCacheKeys(id); }
            };
        }
        public AssetService assets() {
            return new AssetService() {
                public AutoCloseable registerProcessor(String assetType, int priority, AssetProcessor processor) {
                    checkActive();
                    if (assetType == null || !assetType.matches("[a-z0-9_.:/-]{1,128}")) throw new IllegalArgumentException("Error MP-205 :Invalid asset type");
                    RegisteredAssetProcessor entry = new RegisteredAssetProcessor(id, priority, Objects.requireNonNull(processor));
                    var list = assetProcessors.computeIfAbsent(assetType, k -> new CopyOnWriteArrayList<>());
                    list.add(entry); list.sort(Comparator.comparingInt(RegisteredAssetProcessor::priority).reversed());
                    AutoCloseable close = () -> { list.remove(entry); if (list.isEmpty()) assetProcessors.remove(assetType, list); };
                    subscriptions.add(close); return close;
                }
                public java.util.concurrent.CompletableFuture<byte[]> process(String assetType, String resourceName, byte[] input) {
                    checkActive(); return processAssetPipeline(assetType, resourceName, input);
                }
                public Set<String> registeredTypes() { checkActive(); return Set.copyOf(assetProcessors.keySet()); }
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
            return new ExtensionEvents() {
                public AutoCloseable onLanguageChange(Consumer<LanguageChangeEvent> listener) { return subscribe(LanguageChangeEvent.class, listener); }
                public <E extends MultiPlanetEvent> AutoCloseable subscribe(Class<E> type, Consumer<E> listener) {
                    checkActive(); AutoCloseable close = ExtensionManager.this.subscribe(type, listener); subscriptions.add(close); return close;
                }
                public void publish(MultiPlanetEvent event) { checkActive(); ExtensionManager.this.publish(event); }
                public AutoCloseable subscribe(String topic, Consumer<Map<String, String>> listener) {
                    checkActive(); AutoCloseable close = ExtensionManager.this.subscribeTopic(topic, listener); subscriptions.add(close); return close;
                }
                public void publish(String topic, Map<String, String> payload) { checkActive(); ExtensionManager.this.publishTopic(topic, payload); }
            };
        }
        public void registerListener(Listener listener) {
            checkActive();
            Bukkit.getPluginManager().registerEvents(listener, plugin);
            listeners.add(listener);
        }
        public void trackTask(BukkitTask task) { checkActive(); tasks.add(Objects.requireNonNull(task)); }
        public void trackResource(AutoCloseable resource) { checkActive(); resources.add(Objects.requireNonNull(resource)); }
        private void cleanup() {
            active = false;
            for (AutoCloseable close : subscriptions) try { close.close(); } catch (Exception ignored) {}
            for (Listener listener : listeners) HandlerList.unregisterAll(listener);
            for (BukkitTask task : tasks) task.cancel();
            for (AutoCloseable resource : resources) try { resource.close(); } catch (Exception ignored) {}
            synchronized (protectedTerms) {
                for (String term : ownedTerms)
                    protectedTerms.computeIfPresent(term, (k, n) -> n <= 1 ? null : n - 1);
                ownedTerms.clear();
                PluginNameProtector.setExtraProtectedNames(Set.copyOf(protectedTerms.keySet()));
            }
            refreshProtection();
            subscriptions.clear(); listeners.clear(); tasks.clear(); resources.clear();
            assetProcessors.values().forEach(list -> list.removeIf(entry -> entry.owner().equals(id)));
            assetProcessors.entrySet().removeIf(entry -> entry.getValue().isEmpty());
            Set<String> owned = extensionLanguages.remove(id);
            if (owned != null) synchronized (ExtensionManager.this) { for (String code : owned) languages.remove(code); }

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

        publish(new ExtensionDisableEvent(id));
        try {
            item.instance().onDisable();
        } catch (Throwable e) {
            success = false;
            plugin.getLogger().warning(
                    "Error MP-206: Error disabling extension " + id + ": " + e
            );
        }

        try {
            item.context().cleanup();
        } catch (Throwable e) {
            success = false;
            plugin.getLogger().warning(
                    "Error MP-206: Error cleaning extension " + id + ": " + e
            );
        }

        try {
            item.loader().close();
        } catch (IOException e) {
            success = false;
            plugin.getLogger().warning(
                    "Error MP-206: Error closing classloader for " + id + ": " + e.getMessage()
            );
        }

        return success;
    }
}
