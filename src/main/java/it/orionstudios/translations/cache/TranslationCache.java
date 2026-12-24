package it.orionstudios.translations.cache;

import it.orionstudios.MultiPlanet;
import it.orionstudios.utils.MpError;
import org.bukkit.configuration.ConfigurationSection;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;
import redis.clients.jedis.params.ScanParams;
import redis.clients.jedis.resps.ScanResult;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Three level translation cache: RAM (always) + a persistent backend (Redis or a local SQLite
 * file) + the provider itself.
 *
 * <p>The persistent backend is optional and is opened in the background: the plugin stays usable
 * while it connects, and a missing Redis server degrades to the local file instead of killing the
 * whole plugin.</p>
 */
public final class TranslationCache implements AutoCloseable {

    public enum Area {
        CHAT("chat_translations"),
        HOLOGRAM("holograms_translations"),
        GUI("guis_translations"),
        OTHER("other_translations");

        final String table;

        Area(String table) {
            this.table = table;
        }
    }

    public record Key(Area area, String language, String context, String identity,
                      String source, String revision) {
        public Key {
            Objects.requireNonNull(area);
            Objects.requireNonNull(language);
            Objects.requireNonNull(context);
            Objects.requireNonNull(identity);
            Objects.requireNonNull(source);
            Objects.requireNonNull(revision);
        }

        String digest() {
            try {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                for (String part : List.of(language, context, identity, source, revision)) {
                    byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
                    md.update(new byte[]{
                            (byte) (bytes.length >>> 24),
                            (byte) (bytes.length >>> 16),
                            (byte) (bytes.length >>> 8),
                            (byte) bytes.length
                    });
                    md.update(bytes);
                }
                return HexFormat.of().formatHex(md.digest());
            } catch (Exception e) {
                throw new IllegalStateException("Unable to calculate cache key", e);
            }
        }
    }

    /** Persistent storage behind the RAM layer. */
    private interface Backend extends AutoCloseable {
        String name();

        String get(String key) throws Exception;

        void put(String key, String value, int ttlSeconds) throws Exception;

        String getMeta(String key) throws Exception;

        void putMeta(String key, String value) throws Exception;

        long backupAndClear() throws Exception;

        long restoreBackup(int ttlSeconds) throws Exception;

        @Override
        void close();
    }

    private final MultiPlanet plugin;
    private final ExecutorService worker;
    private final Map<String, String> ram;
    private final int capacity;
    private final boolean enabled;
    private final String prefix;
    private final int ttlSeconds;
    private final String requestedBackend;

    private volatile boolean closed;
    private volatile boolean maintenance;
    private volatile Backend backend;

    public TranslationCache(MultiPlanet plugin) {
        this.plugin = Objects.requireNonNull(plugin);
        this.enabled = plugin.getConfig().getBoolean("translation.cache.enabled", true);

        this.capacity = Math.max(100,
                plugin.getConfig().getInt("translation.cache.v2.ram-max-entries", 20000));

        this.ram = Collections.synchronizedMap(new LinkedHashMap<>(1024, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                return size() > capacity;
            }
        });

        this.prefix = normalizePrefix(plugin.getConfig().getString("translation.cache.redis.key-prefix", "multiplanet:"));
        this.ttlSeconds = Math.max(0, plugin.getConfig().getInt("translation.cache.redis.cache-ttl", 0));
        this.requestedBackend = plugin.getConfig()
                .getString("translation.cache.backend", "auto")
                .toLowerCase(Locale.ROOT)
                .trim();

        this.worker = Executors.newFixedThreadPool(4, runnable -> {
            Thread thread = new Thread(runnable, "MultiPlanet-Cache");
            thread.setDaemon(true);
            return thread;
        });
    }

    private static String normalizePrefix(String value) {
        if (value == null || value.isBlank()) return "multiplanet:";
        return value.endsWith(":") ? value : value + ":";
    }

    private String ramKey(Key key) {
        return key.area().name() + ":" + key.digest();
    }

    private String cacheKey(Key key) {
        return prefix + "cache:" + key.area().name().toLowerCase(Locale.ROOT) + ":" + key.digest();
    }

    /** Non blocking read: safe to call from a netty or the main thread. */
    public String getIfPresent(Key key) {
        if (!enabled || key == null) return null;
        return ram.get(ramKey(key));
    }

    public boolean isReady() {
        return enabled && backend != null;
    }

    public String backendName() {
        Backend current = backend;
        if (!enabled) return "disabled";
        return current == null ? "memory (starting)" : current.name();
    }

    /**
     * Opens the persistent backend in the background. The returned future never fails the plugin
     * startup: a Redis failure falls back to the local file when the backend is "auto".
     */
    public CompletableFuture<Void> start() {
        if (!enabled) {
            plugin.logDebug("Translation cache disabled", "DEBUG");
            return CompletableFuture.completedFuture(null);
        }

        return submitInternal(() -> {
            openBackend();
            return null;
        }).thenApply(ignored -> null);
    }

    private void openBackend() {
        if (backend != null) return;

        boolean wantRedis = requestedBackend.equals("redis")
                || (requestedBackend.equals("auto") && redisConfigured());

        if (wantRedis) {
            try {
                backend = new RedisBackend(redisSection(), prefix);
                plugin.getLogger().info("Translation cache backend: Redis");
                return;
            } catch (Exception error) {
                if (requestedBackend.equals("redis")) {
                    MpError.CONN_FAIL.warn(plugin.getLogger(),
                            "Redis cache unreachable, falling back to the local file cache: " + error.getMessage());
                } else {
                    plugin.logDebug("Redis cache unavailable (" + error.getMessage() + "), using the local file cache", "CACHE");
                }
            }
        }

        if (requestedBackend.equals("memory")) {
            plugin.getLogger().info("Translation cache backend: memory only (nothing is persisted)");
            backend = new MemoryBackend();
            return;
        }

        try {
            backend = new SqliteBackend(new File(plugin.getDataFolder(), "translations.db"));
            plugin.getLogger().info("Translation cache backend: local file (translations.db)");
        } catch (Exception error) {
            MpError.DB_LOCKED.warn(plugin.getLogger(),
                    "Unable to open the local translation cache, keeping translations in memory only: " + error.getMessage());
            backend = new MemoryBackend();
        }
    }

    private boolean redisConfigured() {
        ConfigurationSection section = redisSectionOrNull();
        if (section == null) return false;
        String host = section.getString("host", "");
        return host != null && !host.isBlank();
    }

    private ConfigurationSection redisSectionOrNull() {
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("translation.cache.redis");
        return section != null ? section : plugin.getConfig().getConfigurationSection("cache.redis");
    }

    private ConfigurationSection redisSection() {
        ConfigurationSection section = redisSectionOrNull();
        if (section == null) throw new IllegalStateException("Missing translation.cache.redis configuration.");
        return section;
    }

    public CompletableFuture<? extends Object> clearCache() {
        if (!enabled) return CompletableFuture.completedFuture(null);
        if (maintenance) return CompletableFuture.failedFuture(
                new IllegalStateException("Cache maintenance already running"));

        maintenance = true;
        return submit(backend -> {
            long moved = backend.backupAndClear();
            ram.clear();
            return moved;
        }).whenComplete((result, error) -> maintenance = false);
    }

    public CompletableFuture<Boolean> recoveryCache() {
        if (!enabled) return CompletableFuture.completedFuture(false);
        if (maintenance) return CompletableFuture.failedFuture(
                new IllegalStateException("Cache maintenance already running"));

        maintenance = true;
        return submit(backend -> {
            long restored = backend.restoreBackup(ttlSeconds);
            ram.clear();
            return restored > 0;
        }).whenComplete((result, error) -> maintenance = false);
    }

    /** Reads the persistent layer. Resolves to {@code null} instead of failing when unavailable. */
    public CompletableFuture<String> lookup(Key key) {
        if (!enabled || key == null) return CompletableFuture.completedFuture(null);

        String cached = getIfPresent(key);
        if (cached != null) return CompletableFuture.completedFuture(cached);

        return optional(backend -> {
            String value = backend.get(cacheKey(key));
            if (value != null) ram.put(ramKey(key), value);
            return value;
        });
    }

    public CompletableFuture<Void> save(Key key, String translated) {
        if (!enabled || key == null || translated == null || translated.isBlank()) {
            return CompletableFuture.completedFuture(null);
        }

        // the RAM layer is updated even during maintenance, so players keep getting answers
        ram.put(ramKey(key), translated);
        if (maintenance) return CompletableFuture.completedFuture(null);

        return optional(backend -> {
            backend.put(cacheKey(key), translated, ttlSeconds);
            return null;
        }).thenApply(ignored -> null);
    }

    public CompletableFuture<Void> saveOriginal(Area area, String objectKey, String originalJson) {
        if (!enabled) return CompletableFuture.completedFuture(null);
        if (area == null || objectKey == null || originalJson == null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid original snapshot"));
        }
        return saveNamedOriginal(originalsTable(area), objectKey, originalJson);
    }

    public CompletableFuture<String> loadOriginal(Area area, String objectKey) {
        if (!enabled) return CompletableFuture.completedFuture(null);
        return loadNamedOriginal(originalsTable(area), objectKey);
    }

    private String originalsTable(Area area) {
        return switch (area) {
            case HOLOGRAM -> "hologram_originals";
            case OTHER -> throw new IllegalArgumentException(
                    "Use saveTabOriginal/saveScoreboardOriginal for OTHER");
            default -> throw new IllegalArgumentException(
                    "Original snapshots not supported for " + area);
        };
    }

    public CompletableFuture<Void> saveTabOriginal(String key, String json) {
        return saveNamedOriginal("tab_originals", key, json);
    }

    public CompletableFuture<Void> saveScoreboardOriginal(String key, String json) {
        return saveNamedOriginal("scoreboard_originals", key, json);
    }

    public CompletableFuture<String> loadTabOriginal(String key) {
        return loadNamedOriginal("tab_originals", key);
    }

    public CompletableFuture<String> loadScoreboardOriginal(String key) {
        return loadNamedOriginal("scoreboard_originals", key);
    }

    private CompletableFuture<Void> saveNamedOriginal(String table, String key, String json) {
        if (!enabled) return CompletableFuture.completedFuture(null);
        if (key == null || json == null) return CompletableFuture.failedFuture(
                new IllegalArgumentException("Invalid original snapshot"));

        return optional(backend -> {
            backend.putMeta(prefix + "original:" + table + ":" + key, json);
            return null;
        }).thenApply(ignored -> null);
    }

    private CompletableFuture<String> loadNamedOriginal(String table, String key) {
        if (!enabled || key == null) return CompletableFuture.completedFuture(null);
        return optional(backend -> backend.getMeta(prefix + "original:" + table + ":" + key));
    }

    private interface BackendTask<T> {
        T run(Backend backend) throws Exception;
    }

    /** Fails when the backend is not available: used by explicit admin commands. */
    private <T> CompletableFuture<T> submit(BackendTask<T> task) {
        if (closed) return CompletableFuture.failedFuture(new IllegalStateException("Cache closed"));
        Backend current = backend;
        if (current == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Translation cache backend not ready"));
        }
        return submitInternal(() -> task.run(current));
    }

    /** Never fails: used by the translation hot path, where a cache miss is acceptable. */
    private <T> CompletableFuture<T> optional(BackendTask<T> task) {
        Backend current = backend;
        if (closed || current == null) return CompletableFuture.completedFuture(null);

        return submitInternal(() -> task.run(current)).exceptionally(error -> {
            plugin.logDebug("Cache operation failed: " + error.getMessage(), "CACHE");
            return null;
        });
    }

    private <T> CompletableFuture<T> submitInternal(Callable<T> task) {
        if (closed) return CompletableFuture.failedFuture(new IllegalStateException("Cache closed"));

        CompletableFuture<T> future = new CompletableFuture<>();
        try {
            worker.execute(() -> {
                try {
                    future.complete(task.call());
                } catch (Exception ex) {
                    future.completeExceptionally(ex);
                }
            });
        } catch (RejectedExecutionException ex) {
            future.completeExceptionally(ex);
        }
        return future;
    }

    @Override
    public void close() {
        closed = true;
        worker.shutdown();
        try {
            if (!worker.awaitTermination(10, TimeUnit.SECONDS)) worker.shutdownNow();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            worker.shutdownNow();
        }

        Backend current = backend;
        backend = null;
        if (current != null) {
            try {
                current.close();
            } catch (Exception error) {
                plugin.getLogger().log(Level.WARNING, "Error while closing the translation cache", error);
            }
        }
        ram.clear();
    }

    // ------------------------------------------------------------------ backends

    private static final class MemoryBackend implements Backend {
        @Override
        public String name() {
            return "memory";
        }

        @Override
        public String get(String key) {
            return null;
        }

        @Override
        public void put(String key, String value, int ttlSeconds) {
        }

        @Override
        public String getMeta(String key) {
            return null;
        }

        @Override
        public void putMeta(String key, String value) {
        }

        @Override
        public long backupAndClear() {
            return 0L;
        }

        @Override
        public long restoreBackup(int ttlSeconds) {
            return 0L;
        }

        @Override
        public void close() {
        }
    }

    private static final class RedisBackend implements Backend {

        private final JedisPool pool;
        private final String prefix;

        private RedisBackend(ConfigurationSection section, String prefix) {
            this.prefix = prefix;

            String host = section.getString("host", "localhost");
            int port = section.getInt("port", 6379);
            int database = section.getInt("database", 0);
            int timeout = Math.max(500, section.getInt("timeout", 3000));
            String password = section.getString("password", "");

            if (host == null || host.isBlank() || port < 1 || port > 65535 || database < 0) {
                throw new IllegalArgumentException("Invalid Redis configuration.");
            }

            JedisPoolConfig poolConfig = new JedisPoolConfig();
            ConfigurationSection poolSection = section.getConfigurationSection("pool");
            poolConfig.setMaxTotal(poolSection == null ? 16 : Math.max(1, poolSection.getInt("max-total", 16)));
            poolConfig.setMaxIdle(poolSection == null ? 8 : Math.max(1, poolSection.getInt("max-idle", 8)));
            poolConfig.setMinIdle(poolSection == null ? 2 : Math.max(0, poolSection.getInt("min-idle", 2)));
            poolConfig.setTestOnBorrow(true);
            poolConfig.setTestWhileIdle(true);
            poolConfig.setBlockWhenExhausted(true);
            poolConfig.setMaxWait(Duration.ofMillis(timeout));

            this.pool = new JedisPool(poolConfig, host, port, timeout,
                    password == null || password.isEmpty() ? null : password, database);

            try (Jedis jedis = pool.getResource()) {
                jedis.ping();
            } catch (Exception error) {
                pool.close();
                throw error;
            }
        }

        @Override
        public String name() {
            return "redis";
        }

        @Override
        public String get(String key) {
            try (Jedis jedis = pool.getResource()) {
                return jedis.get(key);
            }
        }

        @Override
        public void put(String key, String value, int ttlSeconds) {
            try (Jedis jedis = pool.getResource()) {
                if (ttlSeconds > 0) jedis.setex(key, ttlSeconds, value);
                else jedis.set(key, value);
            }
        }

        @Override
        public String getMeta(String key) {
            return get(key);
        }

        @Override
        public void putMeta(String key, String value) {
            put(key, value, 0);
        }

        @Override
        public long backupAndClear() {
            long moved = 0;
            try (Jedis jedis = pool.getResource()) {
                for (Area area : Area.values()) {
                    String cursor = ScanParams.SCAN_POINTER_START;
                    ScanParams params = new ScanParams()
                            .match(prefix + "cache:" + area.name().toLowerCase(Locale.ROOT) + ":*")
                            .count(500);

                    do {
                        ScanResult<String> result = jedis.scan(cursor, params);
                        cursor = result.getCursor();

                        for (String key : result.getResult()) {
                            String value = jedis.get(key);
                            if (value != null) {
                                jedis.set(prefix + "backup:" + key.substring(prefix.length()), value);
                                moved++;
                            }
                            jedis.del(key);
                        }
                    } while (!ScanParams.SCAN_POINTER_START.equals(cursor));
                }
            }
            return moved;
        }

        @Override
        public long restoreBackup(int ttlSeconds) {
            long restored = 0;
            try (Jedis jedis = pool.getResource()) {
                for (Area area : Area.values()) {
                    String cursor = ScanParams.SCAN_POINTER_START;
                    ScanParams params = new ScanParams()
                            .match(prefix + "backup:cache:" + area.name().toLowerCase(Locale.ROOT) + ":*")
                            .count(500);

                    do {
                        ScanResult<String> result = jedis.scan(cursor, params);
                        cursor = result.getCursor();

                        for (String backup : result.getResult()) {
                            String value = jedis.get(backup);
                            if (value == null) continue;

                            String current = prefix + backup.substring((prefix + "backup:").length());
                            if (ttlSeconds > 0) jedis.setex(current, ttlSeconds, value);
                            else jedis.set(current, value);

                            jedis.del(backup);
                            restored++;
                        }
                    } while (!ScanParams.SCAN_POINTER_START.equals(cursor));
                }
            }
            return restored;
        }

        @Override
        public void close() {
            pool.close();
        }
    }

    /** Local persistent cache: used when Redis is absent or unreachable. */
    private static final class SqliteBackend implements Backend {

        private final Connection connection;

        private SqliteBackend(File file) throws Exception {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IllegalStateException("Unable to create " + parent.getAbsolutePath());
            }

            Class.forName("org.sqlite.JDBC");
            this.connection = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());

            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA busy_timeout = 5000");
                statement.execute("PRAGMA journal_mode = WAL");
                statement.execute("PRAGMA synchronous = NORMAL");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS translation_cache (
                            k TEXT PRIMARY KEY,
                            v TEXT NOT NULL,
                            expires_at INTEGER NOT NULL DEFAULT 0
                        )
                        """);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS translation_cache_backup (
                            k TEXT PRIMARY KEY,
                            v TEXT NOT NULL,
                            expires_at INTEGER NOT NULL DEFAULT 0
                        )
                        """);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS translation_originals (
                            k TEXT PRIMARY KEY,
                            v TEXT NOT NULL
                        )
                        """);
            }
        }

        @Override
        public String name() {
            return "sqlite";
        }

        @Override
        public synchronized String get(String key) throws Exception {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT v, expires_at FROM translation_cache WHERE k = ?")) {
                statement.setString(1, key);
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next()) return null;
                    long expiresAt = result.getLong("expires_at");
                    if (expiresAt > 0 && expiresAt < System.currentTimeMillis()) {
                        delete(key);
                        return null;
                    }
                    return result.getString("v");
                }
            }
        }

        private void delete(String key) throws Exception {
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM translation_cache WHERE k = ?")) {
                statement.setString(1, key);
                statement.executeUpdate();
            }
        }

        @Override
        public synchronized void put(String key, String value, int ttlSeconds) throws Exception {
            long expiresAt = ttlSeconds > 0
                    ? System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(ttlSeconds)
                    : 0L;

            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO translation_cache (k, v, expires_at) VALUES (?, ?, ?)
                    ON CONFLICT(k) DO UPDATE SET v = excluded.v, expires_at = excluded.expires_at
                    """)) {
                statement.setString(1, key);
                statement.setString(2, value);
                statement.setLong(3, expiresAt);
                statement.executeUpdate();
            }
        }

        @Override
        public synchronized String getMeta(String key) throws Exception {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT v FROM translation_originals WHERE k = ?")) {
                statement.setString(1, key);
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? result.getString("v") : null;
                }
            }
        }

        @Override
        public synchronized void putMeta(String key, String value) throws Exception {
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO translation_originals (k, v) VALUES (?, ?)
                    ON CONFLICT(k) DO UPDATE SET v = excluded.v
                    """)) {
                statement.setString(1, key);
                statement.setString(2, value);
                statement.executeUpdate();
            }
        }

        @Override
        public synchronized long backupAndClear() throws Exception {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("DELETE FROM translation_cache_backup");
                long moved = statement.executeUpdate("""
                        INSERT INTO translation_cache_backup (k, v, expires_at)
                        SELECT k, v, expires_at FROM translation_cache
                        """);
                statement.executeUpdate("DELETE FROM translation_cache");
                return moved;
            }
        }

        @Override
        public synchronized long restoreBackup(int ttlSeconds) throws Exception {
            long expiresAt = ttlSeconds > 0
                    ? System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(ttlSeconds)
                    : 0L;

            long restored;
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO translation_cache (k, v, expires_at)
                    SELECT k, v, ? FROM translation_cache_backup
                    ON CONFLICT(k) DO UPDATE SET v = excluded.v, expires_at = excluded.expires_at
                    """)) {
                statement.setLong(1, expiresAt);
                restored = statement.executeUpdate();
            }

            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("DELETE FROM translation_cache_backup");
            }
            return restored;
        }

        @Override
        public synchronized void close() {
            try {
                if (!connection.isClosed()) connection.close();
            } catch (Exception ignored) {
                // the file is flushed by WAL, nothing else to do
            }
        }
    }
}
