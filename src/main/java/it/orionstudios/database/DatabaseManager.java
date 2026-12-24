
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class DatabaseManager {

    private static final long VALIDATION_INTERVAL_MS = 10_000L;

    private final MultiPlanet plugin;
    private final Map<UUID, String> langCache = new ConcurrentHashMap<>();
    private final Set<UUID> loading = ConcurrentHashMap.newKeySet();
    private final ExecutorService ioWorker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "MultiPlanet-DB");
        thread.setDaemon(true);
        return thread;
    });

    private Connection connection;
    private JedisPool redisPool;
    private String type = "sqlite";
    private boolean fallbackActive;
    private volatile long lastValidation;

    public DatabaseManager(MultiPlanet plugin) {
        this.plugin = plugin;
        setupConnection();
        createTables();
    }

    private synchronized void setupConnection() {
        String targetType = plugin.getConfig()
                .getString("database.type", "sqlite")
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

    /**
     * Redis settings for player data. Historically the plugin looked at "cache.redis", which the
     * shipped config.yml never contained: the translation cache section is accepted as well.
     */
    private ConfigurationSection redisSection() {
        for (String path : new String[]{"database.redis", "cache.redis", "translation.cache.redis"}) {
            ConfigurationSection section = plugin.getConfig().getConfigurationSection(path);
            if (section != null) return section;
        }
        return null;
    }

    private void setupRedis() throws SQLException {
        ConfigurationSection cfg = redisSection();
        if (cfg == null) throw new SQLException("Missing database.redis configuration.");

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
        ConfigurationSection section = redisSection();
        String prefix = section == null ? "multiplanet:" : section.getString("key-prefix", "multiplanet:");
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

        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            plugin.getLogger().severe("Error while creating player_languages table: " + e.getMessage());
        }
    }

    private synchronized void checkConnection() throws SQLException {
        long now = System.currentTimeMillis();

        if ("redis".equals(type)) {
            if (redisPool == null || redisPool.isClosed()) {
                throw new SQLException("Redis pool is unavailable.");
            }
            if (now - lastValidation < VALIDATION_INTERVAL_MS) return;
            try (Jedis jedis = redisPool.getResource()) {
                jedis.ping();
                lastValidation = now;
            } catch (Exception e) {
                throw new SQLException("Redis connection is unavailable.", e);
            }
            return;
        }

        if (connection != null && !connection.isClosed()) {
            // isValid() is a network round trip: at most one every VALIDATION_INTERVAL_MS
            if (now - lastValidation < VALIDATION_INTERVAL_MS) return;
            if (connection.isValid(2)) {
                lastValidation = now;
                return;
            }
        }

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
        lastValidation = System.currentTimeMillis();
        createTables();
    }

    /** The language used while a player's preference is still unknown. */
    public String defaultLanguage() {
        return plugin.getLanguages() == null ? "en" : plugin.getLanguages().defaultLanguage();
    }

    public List<String> supportedLanguages() {
        return plugin.getLanguages() == null ? List.of("en") : plugin.getLanguages().codes();
    }

    private boolean isSupported(String language) {
        return language != null
                && plugin.getLanguages() != null
                && plugin.getLanguages().isSupported(language);
    }

    /**
     * RAM only lookup: never touches the database, so it is safe on the server thread and on the
     * netty threads. A miss schedules an asynchronous load and answers with the default language.
     */
    public String getPlayerLanguageCached(UUID uuid) {
        if (uuid == null) return defaultLanguage();
        String cached = langCache.get(uuid);
        if (cached != null) return cached;
        preload(uuid);
        return defaultLanguage();
    }

    public boolean isLanguageCached(UUID uuid) {
        return uuid != null && langCache.containsKey(uuid);
    }

    /** Loads a player's language into the RAM cache off the server threads. */
    public CompletableFuture<String> preload(UUID uuid) {
        if (uuid == null) return CompletableFuture.completedFuture(defaultLanguage());

        String cached = langCache.get(uuid);
        if (cached != null) return CompletableFuture.completedFuture(cached);
        if (!loading.add(uuid)) return CompletableFuture.completedFuture(defaultLanguage());

        try {
            return CompletableFuture
                    .supplyAsync(() -> getPlayerLanguage(uuid), ioWorker)
                    .whenComplete((value, error) -> loading.remove(uuid));
        } catch (Exception error) {
            loading.remove(uuid);
            return CompletableFuture.completedFuture(defaultLanguage());
        }
    }

    /** Drops a player from the RAM cache, normally on quit. */
    public void forget(UUID uuid) {
        if (uuid == null) return;
        langCache.remove(uuid);
        loading.remove(uuid);
    }

    public CompletableFuture<Void> updatePlayerLanguageAsync(UUID uuid, String lang) {
        if (uuid == null || lang == null) return CompletableFuture.completedFuture(null);
        try {
            return CompletableFuture.runAsync(() -> updatePlayerLanguage(uuid, lang), ioWorker);
        } catch (Exception error) {
            updatePlayerLanguage(uuid, lang);
            return CompletableFuture.completedFuture(null);
        }
    }

    public String getPlayerLanguage(UUID uuid) {
        if (uuid == null) return defaultLanguage();

        String cached = langCache.get(uuid);
        if (cached != null) return cached;

        try {
            checkConnection();

            if ("redis".equals(type)) {
                try (Jedis jedis = redisPool.getResource()) {
                    String lang = jedis.get(playerLanguageKey(uuid));
                    if (lang != null && isSupported(lang)) {
                        langCache.put(uuid, lang);
                        return lang;
                    }
                }
                return defaultLanguage();
            }

            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT lang FROM player_languages WHERE uuid = ?")) {
                statement.setString(1, uuid.toString());
                try (ResultSet result = statement.executeQuery()) {
                    if (result.next()) {
                        String lang = result.getString("lang");
                        if (lang != null) {
                            langCache.put(uuid, lang);
                            return lang;
                        }
                    }
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().severe("Error while retrieving player language: " + e.getMessage());
        }
        return defaultLanguage();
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
        if (!isSupported(lang)) return;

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

            if (plugin.getExtensionManager() != null && plugin.isEnabled()) {
                String finalLang = lang;
                // extensions expect to be notified on the server thread
                Bukkit.getScheduler().runTask(plugin, () ->
                        plugin.getExtensionManager().notifyLanguageChanged(uuid, previousLanguage, finalLang));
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
        if (lang == null || !isSupported(lang)) return;

        String target = playerName;
        String language = lang;

        // Bukkit.getOfflinePlayer(String) can hit the network: never run it on the server thread
        ioWorker.execute(() -> {
            @SuppressWarnings("deprecation")
            OfflinePlayer offline = Bukkit.getOfflinePlayer(target);
            updatePlayerLanguage(offline.getUniqueId(), language);
        });
    }
    public synchronized void closeConnection() {
        langCache.clear();
        loading.clear();

        ioWorker.shutdown();
        try {
            if (!ioWorker.awaitTermination(5, TimeUnit.SECONDS)) ioWorker.shutdownNow();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            ioWorker.shutdownNow();
        }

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
