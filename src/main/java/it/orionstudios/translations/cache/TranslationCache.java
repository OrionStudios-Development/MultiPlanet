
package it.orionstudios.translations.cache;

import it.orionstudios.MultiPlanet;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;
import redis.clients.jedis.params.ScanParams;
import redis.clients.jedis.resps.ScanResult;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.logging.Level;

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

    private final MultiPlanet plugin;
    private final ExecutorService worker;
    private final Map<String, String> ram;
    private final int capacity;
    private final boolean enabled;
    private final String prefix;
    private final int ttlSeconds;

    private volatile boolean closed;
    private volatile boolean maintenance;
    private volatile JedisPool pool;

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

        this.worker = Executors.newFixedThreadPool(4, runnable -> {
            Thread thread = new Thread(runnable, "MultiPlanet-RedisCache");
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

    private String redisKey(Key key) {
        return prefix + "cache:" + key.area().name().toLowerCase() + ":" + key.digest();
    }

    private String backupPattern(Area area) {
        return prefix + "backup:cache:" + area.name().toLowerCase() + ":*";
    }

    private String backupKey(String originalKey) {
        return prefix + "backup:" + originalKey.substring(prefix.length());
    }

    public String getIfPresent(Key key) {
        if (!enabled || key == null) return null;
        return ram.get(ramKey(key));
    }

    public CompletableFuture<Void> start() {
        if (!enabled) {
            plugin.logDebug("Translation cache disabled", "DEBUG");
            return CompletableFuture.completedFuture(null);
        }

        return submitInternal(() -> {
            openPool();
            try (Jedis jedis = pool.getResource()) {
                jedis.ping();
            }
            plugin.logDebug("Translation cache connected", "DEBUG");
            return null;
        });
    }

    private void openPool() {
        if (pool != null && !pool.isClosed()) return;

        var section = plugin.getConfig().getConfigurationSection("translation.cache.redis");
        if (section == null) {
            throw new IllegalStateException("Missing translator.cache.redis configuration.");
        }

        String host = section.getString("host", "localhost");
        int port = section.getInt("port", 6379);
        int database = section.getInt("database", 0);
        int timeout = Math.max(500, section.getInt("timeout", 3000));
        String password = section.getString("password", "");

        if (host == null || host.isBlank() || port < 1 || port > 65535 || database < 0) {
            throw new IllegalArgumentException("Invalid Redis configuration.");
        }

        var poolConfig = new JedisPoolConfig();
        var poolSection = section.getConfigurationSection("pool");
        poolConfig.setMaxTotal(poolSection == null ? 16 : Math.max(1, poolSection.getInt("max-total", 16)));
        poolConfig.setMaxIdle(poolSection == null ? 8 : Math.max(1, poolSection.getInt("max-idle", 8)));
        poolConfig.setMinIdle(poolSection == null ? 2 : Math.max(0, poolSection.getInt("min-idle", 2)));
        poolConfig.setTestOnBorrow(true);
        poolConfig.setTestWhileIdle(true);
        poolConfig.setBlockWhenExhausted(true);
        poolConfig.setMaxWait(Duration.ofMillis(timeout));

        pool = new JedisPool(poolConfig, host, port, timeout,
                password == null || password.isEmpty() ? null : password, database);
    }

    public CompletableFuture<? extends Object> clearCache() {
        if (!enabled) return CompletableFuture.completedFuture(null);
        if (maintenance) return CompletableFuture.failedFuture(
                new IllegalStateException("Cache maintenance already running"));

        maintenance = true;
        return submit(() -> {
            try (Jedis jedis = pool.getResource()) {
                for (Area area : Area.values()) {
                    String cursor = ScanParams.SCAN_POINTER_START;
                    ScanParams params = new ScanParams().match(
                            prefix + "cache:" + area.name().toLowerCase() + ":*").count(500);

                    do {
                        ScanResult<String> result = jedis.scan(cursor, params);
                        cursor = result.getCursor();

                        for (String key : result.getResult()) {
                            String value = jedis.get(key);
                            if (value != null) jedis.set(backupKey(key), value);
                            jedis.del(key);
                        }
                    } while (!ScanParams.SCAN_POINTER_START.equals(cursor));
                }
            }
            ram.clear();
            return null;
        }).whenComplete((result, error) -> maintenance = false);
    }

    public CompletableFuture<Boolean> recoveryCache() {
        if (!enabled) return CompletableFuture.completedFuture(false);
        if (maintenance) return CompletableFuture.failedFuture(
                new IllegalStateException("Cache maintenance already running"));

        maintenance = true;
        return submit(() -> {
            long restored = 0;

            try (Jedis jedis = pool.getResource()) {
                for (Area area : Area.values()) {
                    String cursor = ScanParams.SCAN_POINTER_START;
                    ScanParams params = new ScanParams().match(backupPattern(area)).count(500);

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

            ram.clear();
            return restored > 0;
        }).whenComplete((result, error) -> maintenance = false);
    }

    public CompletableFuture<String> lookup(Key key) {
        if (!enabled || key == null) return CompletableFuture.completedFuture(null);

        String cached = getIfPresent(key);
        if (cached != null) return CompletableFuture.completedFuture(cached);

        return submit(() -> {
            try (Jedis jedis = pool.getResource()) {
                String value = jedis.get(redisKey(key));
                if (value != null) ram.put(ramKey(key), value);
                return value;
            }
        });
    }

    public CompletableFuture<Void> save(Key key, String translated) {
        if (!enabled || key == null || translated == null || translated.isBlank()) {
            return CompletableFuture.completedFuture(null);
        }
        if (maintenance) return CompletableFuture.failedFuture(
                new IllegalStateException("Cache maintenance in progress"));

        return submit(() -> {
            try (Jedis jedis = pool.getResource()) {
                if (ttlSeconds > 0) jedis.setex(redisKey(key), ttlSeconds, translated);
                else jedis.set(redisKey(key), translated);
            }
            ram.put(ramKey(key), translated);
            return null;
        });
    }

    public CompletableFuture<Void> saveOriginal(Area area, String objectKey, String originalJson) {
        if (!enabled) return CompletableFuture.completedFuture(null);
        if (area == null || objectKey == null || originalJson == null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid original snapshot"));
        }

        return submit(() -> {
            try (Jedis jedis = pool.getResource()) {
                jedis.set(prefix + "original:" + originalsTable(area) + ":" + objectKey, originalJson);
            }
            return null;
        });
    }

    public CompletableFuture<String> loadOriginal(Area area, String objectKey) {
        if (!enabled) return CompletableFuture.completedFuture(null);
        String table = originalsTable(area);

        return submit(() -> {
            try (Jedis jedis = pool.getResource()) {
                return jedis.get(prefix + "original:" + table + ":" + objectKey);
            }
        });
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

        return submit(() -> {
            try (Jedis jedis = pool.getResource()) {
                jedis.set(prefix + "original:" + table + ":" + key, json);
            }
            return null;
        });
    }

    private CompletableFuture<String> loadNamedOriginal(String table, String key) {
        if (!enabled || key == null) return CompletableFuture.completedFuture(null);

        return submit(() -> {
            try (Jedis jedis = pool.getResource()) {
                return jedis.get(prefix + "original:" + table + ":" + key);
            }
        });
    }

    private <T> CompletableFuture<T> submit(Callable<T> task) {
        if (!enabled) return CompletableFuture.completedFuture(null);
        if (closed) return CompletableFuture.failedFuture(new IllegalStateException("Cache closed"));
        if (pool == null || pool.isClosed()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Redis cache not started"));
        }
        return submitInternal(task);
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
                    plugin.getLogger().log(Level.WARNING, "Redis cache operation failed", ex);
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

        JedisPool current = pool;
        pool = null;
        if (current != null) current.close();
    }
}
