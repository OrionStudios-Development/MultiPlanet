
package it.orionstudios.database;

import it.orionstudios.MultiPlanet;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;
import java.io.File;
import java.sql.*;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class DatabaseManager {
    private static final List<String> BUILTIN_LANGUAGES = Arrays.asList("it", "en", "es");
    private boolean isValidLanguage(String language) {
        if (language == null) return false;
        String code = language.toLowerCase(Locale.ROOT);
        return BUILTIN_LANGUAGES.contains(code) || (plugin.getExtensionManager() != null && plugin.getExtensionManager().isLanguageRegistered(code));
    }

    private final MultiPlanet plugin;
    private final Map<UUID, String> langCache = new ConcurrentHashMap<>();

    private Connection connection;
    private JedisPool redisPool;
    private String type = "h2";
    private boolean fallbackActive;

    public DatabaseManager(MultiPlanet plugin) {
        this.plugin = plugin;
        setupConnection();
        createTables();
    }

    private synchronized void setupConnection() {
        String targetType = plugin.getConfig()
                .getString("database.type", "h2")
                .toLowerCase(Locale.ROOT);

        switch (targetType) {
            case "mysql" -> setupSqlWithFallback("mysql");
            case "mariadb" -> setupSqlWithFallback("mariadb");
            case "redis" -> {
                try {
                    setupRedis();
                } catch (Exception e) {
                    plugin.getLogger().severe("Unable to connect to Redis for player data: " + e.getMessage());
                    type = "redis";
                }
            }
            case "sqlite" -> {
                try {
                    setupSQLite();
                } catch (SQLException e) {
                    plugin.getLogger().severe("Unable to initialize SQLite: " + e.getMessage());
                    connection = null;
                }
            }
            case "h2" -> {
                try {
                    setupH2();
                } catch (SQLException e) {
                    plugin.getLogger().severe("Unable to initialize H2: " + e.getMessage());
                    connection = null;
                }
            }
            default -> {
                plugin.getLogger().warning("Invalid database.type: " + targetType + ". Using H2.");
                try {
                    setupH2();
                } catch (SQLException e) {
                    plugin.getLogger().severe("Unable to initialize H2: " + e.getMessage());
                    connection = null;
                }
            }
        }
    }

    private void setupSqlWithFallback(String requestedType) {
        try {
            if ("mysql".equals(requestedType)) setupMySQL();
            else setupMariaDB();
        } catch (SQLException | ClassNotFoundException e) {
            plugin.getLogger().warning("Using H2 as fallback.");
            try {
                setupH2();
                fallbackActive = true;
            } catch (SQLException ex) {
                plugin.getLogger().severe("Unable to initialize H2: " + ex.getMessage());
                connection = null;
            }
        }
    }

    private ConfigurationSection getDatabaseCredentials() throws SQLException {
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("database.database");
        if (section == null) throw new SQLException("Missing database.database configuration.");
        return section;
    }

    private void setupMySQL() throws SQLException, ClassNotFoundException {
        ConfigurationSection cfg = getDatabaseCredentials();
        Class.forName("com.mysql.cj.jdbc.Driver");

        String host = cfg.getString("host", "localhost");
        int port = cfg.getInt("port", 3306);
        String db = cfg.getString("database", "multiplanet");
        validateSqlAddress(host, port, db);

        String url = "jdbc:mysql://" + host + ":" + port + "/" + db
                + "?useSSL=" + cfg.getBoolean("useSSL", false)
                + "&connectTimeout=4000&socketTimeout=4000&serverTimezone=UTC";

        connection = DriverManager.getConnection(url,
                cfg.getString("username", "root"), cfg.getString("password", ""));
        type = "mysql";
        fallbackActive = false;
        plugin.getLogger().info("Connected to MySQL database.");
    }

    private void setupMariaDB() throws SQLException, ClassNotFoundException {
        ConfigurationSection cfg = getDatabaseCredentials();
        Class.forName("org.mariadb.jdbc.Driver");

        String host = cfg.getString("host", "localhost");
        int port = cfg.getInt("port", 3306);
        String db = cfg.getString("database", "multiplanet");
        validateSqlAddress(host, port, db);

        String url = "jdbc:mariadb://" + host + ":" + port + "/" + db
                + "?connectTimeout=4000&socketTimeout=4000&sslMode="
                + (cfg.getBoolean("useSSL", false) ? "verify-full" : "disable");

        connection = DriverManager.getConnection(url,
                cfg.getString("username", "root"), cfg.getString("password", ""));
        type = "mariadb";
        fallbackActive = false;
        plugin.getLogger().info("Connected to MariaDB database.");
    }

    private void validateSqlAddress(String host, int port, String database) throws SQLException {
        if (host == null || !host.matches("[a-zA-Z0-9._:-]+")
                || port < 1 || port > 65535
                || database == null || !database.matches("[a-zA-Z0-9_]+")) {
            throw new SQLException("Invalid host, port, or database name.");
        }
    }

    private void setupSQLite() throws SQLException {
        File folder = plugin.getDataFolder();
        if (!folder.exists() && !folder.mkdirs()) {
            throw new SQLException("Unable to create plugin directory.");
        }

        File databaseFile = new File(folder, "languages.db");
        connection = DriverManager.getConnection("jdbc:sqlite:" + databaseFile.getAbsolutePath());
        type = "sqlite";

        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout = 5000");
            statement.execute("PRAGMA journal_mode = WAL");
            statement.execute("PRAGMA synchronous = NORMAL");
        }

        plugin.getLogger().info("Connected to SQLite database: " + databaseFile.getName());
    }

    private void setupRedis() throws SQLException {
        ConfigurationSection cfg = plugin.getConfig().getConfigurationSection("cache.redis");
        if (cfg == null) throw new SQLException("Missing cache.redis configuration.");

        String host = cfg.getString("host", "localhost");
        int port = cfg.getInt("port", 6379);
        int database = cfg.getInt("database", 0);
        int timeout = Math.max(500, cfg.getInt("timeout", 3000));
        String password = cfg.getString("password", "");

        if (host == null || host.isBlank() || port < 1 || port > 65535 || database < 0) {
            throw new SQLException("Invalid Redis configuration.");
        }

        JedisPoolConfig poolConfig = new JedisPoolConfig();
        ConfigurationSection pool = cfg.getConfigurationSection("pool");
        poolConfig.setMaxTotal(pool == null ? 16 : Math.max(1, pool.getInt("max-total", 16)));
        poolConfig.setMaxIdle(pool == null ? 8 : Math.max(1, pool.getInt("max-idle", 8)));
        poolConfig.setMinIdle(pool == null ? 2 : Math.max(0, pool.getInt("min-idle", 2)));
        poolConfig.setTestOnBorrow(true);
        poolConfig.setTestWhileIdle(true);
        poolConfig.setBlockWhenExhausted(true);
        poolConfig.setMaxWait(Duration.ofMillis(timeout));

        redisPool = new JedisPool(poolConfig, host, port, timeout,
                password == null || password.isEmpty() ? null : password, database);

        try (Jedis jedis = redisPool.getResource()) {
            jedis.ping();
        } catch (Exception e) {
            redisPool.close();
            redisPool = null;
            throw new SQLException("Redis connection failed: " + e.getMessage(), e);
        }

        type = "redis";
        fallbackActive = false;
        plugin.getLogger().info("Connected to Redis for player data.");
    }

    private String redisPrefix() {
        String prefix = plugin.getConfig().getString("cache.redis.key-prefix", "multiplanet:");
        if (prefix == null || prefix.isBlank()) prefix = "multiplanet:";
        return prefix.endsWith(":") ? prefix : prefix + ":";
    }

    private String playerLanguageKey(UUID uuid) {
        return redisPrefix() + "player-language:" + uuid;
    }

    private synchronized void createTables() {
        if ("redis".equals(type) || connection == null) return;

        String sql = """
                CREATE TABLE IF NOT EXISTS player_languages (
                    uuid VARCHAR(36) PRIMARY KEY,
                    lang VARCHAR(10) NOT NULL
                )
                """;
        String extensionSql = """
                CREATE TABLE IF NOT EXISTS EXTENSIONS (
                    extension_id VARCHAR(64) NOT NULL,
                    cache_key VARCHAR(512) NOT NULL,
                    cache_value TEXT NOT NULL,
                    expires_at BIGINT NOT NULL DEFAULT 0,
                    updated_at BIGINT NOT NULL,
                    PRIMARY KEY (extension_id, cache_key)
                )
                """;

        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
            statement.execute(extensionSql);
            statement.executeUpdate("DELETE FROM EXTENSIONS WHERE expires_at > 0 AND expires_at <= " + System.currentTimeMillis());
        } catch (SQLException e) {
            plugin.getLogger().severe("Error while creating database tables: " + e.getMessage());
        }
    }

    private synchronized void checkConnection() throws SQLException {
        if ("redis".equals(type)) {
            if (redisPool == null || redisPool.isClosed()) {
                throw new SQLException("Redis pool is unavailable.");
            }
            try (Jedis jedis = redisPool.getResource()) {
                jedis.ping();
            } catch (Exception e) {
                throw new SQLException("Redis connection is unavailable.", e);
            }
            return;
        }

        if (connection != null && !connection.isClosed() && connection.isValid(2)) return;

        if (fallbackActive) {
            String requested = plugin.getConfig().getString("database.type", "sqlite")
                    .toLowerCase(Locale.ROOT);
            try {
                if ("mysql".equals(requested)) setupMySQL();
                else if ("mariadb".equals(requested)) setupMariaDB();
                createTables();
                return;
            } catch (SQLException | ClassNotFoundException ignored) {
            }
        }

        if (connection != null && !connection.isClosed()) connection.close();
        setupConnection();

        if (connection == null || connection.isClosed()) {
            throw new SQLException("No database connection available.");
        }
        createTables();
    }

    public String getPlayerLanguage(UUID uuid) {
        if (uuid == null) return "en";

        String cached = langCache.get(uuid);
        if (cached != null && isValidLanguage(cached)) return cached;
        if (cached != null) langCache.remove(uuid);

        try {
            checkConnection();

            if ("redis".equals(type)) {
                try (Jedis jedis = redisPool.getResource()) {
                    String lang = jedis.get(playerLanguageKey(uuid));
                    if (lang != null && isValidLanguage(lang)) {
                        langCache.put(uuid, lang);
                        return lang;
                    }
                }
                return "en";
            }

            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT lang FROM player_languages WHERE uuid = ?")) {
                statement.setString(1, uuid.toString());
                try (ResultSet result = statement.executeQuery()) {
                    if (result.next()) {
                        String lang = result.getString("lang");
                        if (lang != null && isValidLanguage(lang)) {
                            lang = lang.toLowerCase(Locale.ROOT);
                            langCache.put(uuid, lang);
                            return lang;
                        }
                    }
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().severe("Error while retrieving player language: " + e.getMessage());
        }
        return "en";
    }

    public boolean hasLanguageSet(UUID uuid) {
        if (uuid == null) return false;
        if (langCache.containsKey(uuid)) return true;

        try {
            checkConnection();

            if ("redis".equals(type)) {
                try (Jedis jedis = redisPool.getResource()) {
                    return jedis.exists(playerLanguageKey(uuid));
                }
            }

            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT 1 FROM player_languages WHERE uuid = ?")) {
                statement.setString(1, uuid.toString());
                try (ResultSet result = statement.executeQuery()) {
                    return result.next();
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().severe("Error while checking player language: " + e.getMessage());
            return false;
        }
    }

    public void updatePlayerLanguage(UUID uuid, String lang) {
        if (uuid == null || lang == null) return;

        lang = lang.toLowerCase(Locale.ROOT);
        if (!isValidLanguage(lang)) return;

        String previousLanguage = getPlayerLanguage(uuid);

        try {
            checkConnection();

            if ("redis".equals(type)) {
                try (Jedis jedis = redisPool.getResource()) {
                    jedis.set(playerLanguageKey(uuid), lang);
                }
            } else {
                String sql = switch (type) {
                    case "mysql", "mariadb" -> """
                            INSERT INTO player_languages (uuid, lang) VALUES (?, ?)
                            ON DUPLICATE KEY UPDATE lang = VALUES(lang)
                            """;
                    case "h2" -> """
                            MERGE INTO player_languages (uuid, lang)
                            KEY(uuid) VALUES (?, ?)
                            """;
                    default -> """
                            INSERT INTO player_languages (uuid, lang) VALUES (?, ?)
                            ON CONFLICT(uuid) DO UPDATE SET lang = excluded.lang
                            """;
                };

                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setString(1, uuid.toString());
                    statement.setString(2, lang);
                    statement.executeUpdate();
                }
            }

            langCache.put(uuid, lang);
            if (plugin.getExtensionManager() != null) {
                plugin.getExtensionManager().notifyLanguageChanged(uuid, previousLanguage, lang);
            }
        } catch (SQLException e) {
            plugin.getLogger().severe("Error while updating player language: " + e.getMessage());
        }
    }

    private void setupH2() throws SQLException {
        File folder = plugin.getDataFolder();

        if (!folder.exists() && !folder.mkdirs()) {
            throw new SQLException("Unable to create plugin directory.");
        }

        File databaseFile = new File(folder, "languages");
        String path = databaseFile.getAbsolutePath().replace('\\', '/');

        try {
            Class.forName("org.h2.Driver");
        } catch (ClassNotFoundException e) {
            throw new SQLException("H2 driver not found. Add H2 to your dependencies.", e);
        }

        connection = DriverManager.getConnection(
                "jdbc:h2:file:" + path + ";DB_CLOSE_ON_EXIT=FALSE",
                "sa",
                ""
        );

        type = "h2";
        fallbackActive = false;

        plugin.getLogger().info("Connected to H2 database: languages.mv.db");
    }

    public void updatePlayerLanguageByName(String playerName, String lang) {
        if (playerName == null || !playerName.matches("^[a-zA-Z0-9_]{1,16}$")) return;
        if (lang == null || !isValidLanguage(lang)) return;

        @SuppressWarnings("deprecation")
        OfflinePlayer target = Bukkit.getOfflinePlayer(playerName);
        updatePlayerLanguage(target.getUniqueId(), lang);
    }
    // ---------------------------------------------------------------------
    // Extension persistent cache. SQL backends store data in EXTENSIONS;
    // Redis uses an isolated keyspace with the same namespace semantics.
    // ---------------------------------------------------------------------
    private String extensionRedisKey(String extensionId, String key) {
        return redisPrefix() + "extensions:" + extensionId + ":" + key;
    }

    private void validateExtensionCacheInput(String extensionId, String key) {
        if (extensionId == null || !extensionId.matches("[a-z0-9][a-z0-9_-]{1,63}"))
            throw new IllegalArgumentException("Invalid extension ID");
        if (key == null || key.isBlank() || key.length() > 512 || key.indexOf('\0') >= 0)
            throw new IllegalArgumentException("Invalid extension cache key");
    }

    public synchronized String getExtensionCache(String extensionId, String key) {
        validateExtensionCacheInput(extensionId, key);
        try {
            checkConnection();
            if ("redis".equals(type)) {
                try (Jedis jedis = redisPool.getResource()) { return jedis.get(extensionRedisKey(extensionId, key)); }
            }
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT cache_value, expires_at FROM EXTENSIONS WHERE extension_id = ? AND cache_key = ?")) {
                ps.setString(1, extensionId); ps.setString(2, key);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    long expires = rs.getLong("expires_at");
                    if (expires > 0 && expires <= System.currentTimeMillis()) {
                        removeExtensionCache(extensionId, key); return null;
                    }
                    return rs.getString("cache_value");
                }
            }
        } catch (Exception e) { plugin.getLogger().warning("Extension cache read failed [" + extensionId + "]: " + e.getMessage()); return null; }
    }

    public synchronized void putExtensionCache(String extensionId, String key, String value, long ttlSeconds) {
        validateExtensionCacheInput(extensionId, key);
        if (value == null) throw new IllegalArgumentException("Cache value cannot be null");
        long now = System.currentTimeMillis();
        long expires = ttlSeconds <= 0 ? 0 : now + Math.min(ttlSeconds, 31_536_000L) * 1000L;
        try {
            checkConnection();
            if ("redis".equals(type)) {
                try (Jedis jedis = redisPool.getResource()) {
                    String redisKey = extensionRedisKey(extensionId, key);
                    if (ttlSeconds > 0) jedis.setex(redisKey, Math.min(ttlSeconds, 31_536_000L), value);
                    else jedis.set(redisKey, value);
                }
                return;
            }
            String sql = switch (type) {
                case "mysql", "mariadb" -> "INSERT INTO EXTENSIONS (extension_id, cache_key, cache_value, expires_at, updated_at) VALUES (?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE cache_value=VALUES(cache_value), expires_at=VALUES(expires_at), updated_at=VALUES(updated_at)";
                case "h2" -> "MERGE INTO EXTENSIONS (extension_id, cache_key, cache_value, expires_at, updated_at) KEY(extension_id, cache_key) VALUES (?, ?, ?, ?, ?)";
                default -> "INSERT INTO EXTENSIONS (extension_id, cache_key, cache_value, expires_at, updated_at) VALUES (?, ?, ?, ?, ?) ON CONFLICT(extension_id, cache_key) DO UPDATE SET cache_value=excluded.cache_value, expires_at=excluded.expires_at, updated_at=excluded.updated_at";
            };
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, extensionId); ps.setString(2, key); ps.setString(3, value); ps.setLong(4, expires); ps.setLong(5, now); ps.executeUpdate();
            }
        } catch (Exception e) { plugin.getLogger().warning("Extension cache write failed [" + extensionId + "]: " + e.getMessage()); }
    }

    public synchronized boolean removeExtensionCache(String extensionId, String key) {
        validateExtensionCacheInput(extensionId, key);
        try {
            checkConnection();
            if ("redis".equals(type)) { try (Jedis jedis = redisPool.getResource()) { return jedis.del(extensionRedisKey(extensionId, key)) > 0; } }
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM EXTENSIONS WHERE extension_id = ? AND cache_key = ?")) {
                ps.setString(1, extensionId); ps.setString(2, key); return ps.executeUpdate() > 0;
            }
        } catch (Exception e) { plugin.getLogger().warning("Extension cache delete failed [" + extensionId + "]: " + e.getMessage()); return false; }
    }

    public synchronized void clearExtensionCache(String extensionId) {
        if (extensionId == null || !extensionId.matches("[a-z0-9][a-z0-9_-]{1,63}")) throw new IllegalArgumentException("Invalid extension ID");
        try {
            checkConnection();
            if ("redis".equals(type)) {
                try (Jedis jedis = redisPool.getResource()) {
                    String pattern = extensionRedisKey(extensionId, "*"); String cursor = "0";
                    do { var result = jedis.scan(cursor, new redis.clients.jedis.params.ScanParams().match(pattern).count(500)); cursor = result.getCursor(); if (!result.getResult().isEmpty()) jedis.del(result.getResult().toArray(String[]::new)); } while (!"0".equals(cursor));
                } return;
            }
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM EXTENSIONS WHERE extension_id = ?")) { ps.setString(1, extensionId); ps.executeUpdate(); }
        } catch (Exception e) { plugin.getLogger().warning("Extension cache clear failed [" + extensionId + "]: " + e.getMessage()); }
    }

    public synchronized java.util.Set<String> getExtensionCacheKeys(String extensionId) {
        if (extensionId == null || !extensionId.matches("[a-z0-9][a-z0-9_-]{1,63}")) throw new IllegalArgumentException("Invalid extension ID");
        java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        try {
            checkConnection();
            if ("redis".equals(type)) {
                try (Jedis jedis = redisPool.getResource()) {
                    String cursor = "0"; do { var result = jedis.scan(cursor, new redis.clients.jedis.params.ScanParams().match(extensionRedisKey(extensionId, "*")).count(500)); cursor = result.getCursor(); for (String full : result.getResult()) keys.add(full.substring(extensionRedisKey(extensionId, "").length())); } while (!"0".equals(cursor));
                } return java.util.Set.copyOf(keys);
            }
            try (PreparedStatement ps = connection.prepareStatement("SELECT cache_key FROM EXTENSIONS WHERE extension_id = ? AND (expires_at = 0 OR expires_at > ?)")) {
                ps.setString(1, extensionId); ps.setLong(2, System.currentTimeMillis()); try (ResultSet rs = ps.executeQuery()) { while (rs.next()) keys.add(rs.getString(1)); }
            }
        } catch (Exception e) { plugin.getLogger().warning("Extension cache key listing failed [" + extensionId + "]: " + e.getMessage()); }
        return java.util.Set.copyOf(keys);
    }

    @Deprecated
    public synchronized String getCachedTranslation(String cacheType, String cacheKey) {
        if (cacheType == null || cacheKey == null) return null;
        try {
            ConfigurationSection cfg = plugin.getConfig().getConfigurationSection("cache.redis");
            if (cfg == null) return null;
            ensureLegacyRedisPool(cfg);

            try (Jedis jedis = redisPool.getResource()) {
                return jedis.hget(legacyTranslationKey(cacheType, cacheKey), "translated");
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Error while reading legacy Redis cache: " + e.getMessage());
            return null;
        }
    }

    @Deprecated
    public synchronized void saveCachedTranslation(String cacheType, String cacheKey,
                                                   String sourceText, String translatedText) {
        if (cacheType == null || cacheKey == null || sourceText == null
                || translatedText == null || translatedText.isBlank()) return;

        try {
            ConfigurationSection cfg = plugin.getConfig().getConfigurationSection("cache.redis");
            if (cfg == null) return;
            ensureLegacyRedisPool(cfg);

            try (Jedis jedis = redisPool.getResource()) {
                String key = legacyTranslationKey(cacheType, cacheKey);
                jedis.hset(key, "source", sourceText);
                jedis.hset(key, "translated", translatedText);
                int ttl = Math.max(0, cfg.getInt("cache-ttl", 0));
                if (ttl > 0) jedis.expire(key, ttl);
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Error while saving legacy Redis cache: " + e.getMessage());
        }
    }

    private String legacyTranslationKey(String cacheType, String cacheKey) {
        return redisPrefix() + "legacy-translation:" + cacheType + ":" + cacheKey;
    }

    private void ensureLegacyRedisPool(ConfigurationSection cfg) {
        if (redisPool != null && !redisPool.isClosed()) return;

        String host = cfg.getString("host", "localhost");
        int port = cfg.getInt("port", 6379);
        int timeout = Math.max(500, cfg.getInt("timeout", 3000));
        String password = cfg.getString("password", "");
        int database = cfg.getInt("database", 0);

        JedisPoolConfig poolConfig = new JedisPoolConfig();
        ConfigurationSection pool = cfg.getConfigurationSection("pool");
        poolConfig.setMaxTotal(pool == null ? 16 : Math.max(1, pool.getInt("max-total", 16)));
        poolConfig.setMaxIdle(pool == null ? 8 : Math.max(1, pool.getInt("max-idle", 8)));
        poolConfig.setMinIdle(pool == null ? 2 : Math.max(0, pool.getInt("min-idle", 2)));
        poolConfig.setMaxWait(Duration.ofMillis(timeout));

        redisPool = new JedisPool(poolConfig, host, port, timeout,
                password == null || password.isEmpty() ? null : password, database);
    }

    public synchronized void closeConnection() {
        langCache.clear();

        try {
            if (connection != null && !connection.isClosed()) connection.close();
        } catch (SQLException e) {
            plugin.getLogger().warning("Error while closing database connection: " + e.getMessage());
        }

        if (redisPool != null) {
            redisPool.close();
            redisPool = null;
        }
    }

    public Connection getConnection() throws SQLException {
        if ("redis".equals(type)) {
            throw new SQLException("The selected database is Redis: no JDBC connection is available.");
        }
        checkConnection();
        return connection;
    }
}
