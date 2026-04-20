package it.orionstudios.database;

import it.orionstudios.MultiPlanet;
import org.bukkit.configuration.ConfigurationSection;
import java.sql.*;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class DatabaseManager {
    private Connection connection;
    private final MultiPlanet plugin;
    private final Map<UUID, String> langCache = new ConcurrentHashMap<>();
    private String type;

    public DatabaseManager(MultiPlanet plugin) {
        this.plugin = plugin;
        setupConnection();
        createTable();
    }

    private void setupConnection() {
        this.type = plugin.getConfig().getString("database.type", "sqlite").toLowerCase();

        try {
            if (type.equals("mysql")) {
                ConfigurationSection config = plugin.getConfig().getConfigurationSection("database.mysql");
                if (config == null) {
                    plugin.getLogger().severe("MySQL section missing in config! Falling back to SQLite.");
                    setupSQLite();
                    return;
                }

                String host = config.getString("host");
                int port = config.getInt("port");
                String db = config.getString("database");
                String user = config.getString("username");
                String pass = config.getString("password");
                boolean ssl = config.getBoolean("useSSL");

                String url = String.format("jdbc:mysql://%s:%d/%s?useSSL=%b&autoReconnect=true", host, port, db, ssl);
                connection = DriverManager.getConnection(url, user, pass);
                plugin.getLogger().info("Connected to online MySQL database.");
            } else {
                setupSQLite();
            }
        } catch (SQLException e) {
            plugin.getLogger().severe("Could not connect to database! Error: " + e.getMessage());
        }
    }

    private void setupSQLite() throws SQLException {
        if (!plugin.getDataFolder().exists()) plugin.getDataFolder().mkdirs();
        String url = "jdbc:sqlite:" + plugin.getDataFolder() + "/languages.db";
        connection = DriverManager.getConnection(url);
        plugin.getLogger().info("Using local SQLite database.");
    }

    private void createTable() {
        try (Statement s = connection.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS player_languages (uuid VARCHAR(36) PRIMARY KEY, lang VARCHAR(10))");
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    // Metodo per gestire la riconnessione automatica (fondamentale per DB online)
    private void checkConnection() throws SQLException {
        if (connection == null || connection.isClosed()) {
            setupConnection();
        }
    }

    public String getPlayerLanguage(UUID uuid) {
        if (langCache.containsKey(uuid)) return langCache.get(uuid);

        try {
            checkConnection();
            try (PreparedStatement ps = connection.prepareStatement("SELECT lang FROM player_languages WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                ResultSet rs = ps.executeQuery();
                if (rs.next()) {
                    String lang = rs.getString("lang");
                    langCache.put(uuid, lang);
                    return lang;
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return "en";
    }

    public boolean hasLanguageSet(UUID uuid) {
        if (langCache.containsKey(uuid)) return true;

        try {
            checkConnection();
            try (PreparedStatement ps = connection.prepareStatement("SELECT 1 FROM player_languages WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                ResultSet rs = ps.executeQuery();
                return rs.next();
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return false;
    }

    public void updatePlayerLanguage(UUID uuid, String lang) {
        langCache.put(uuid, lang);

        try {
            checkConnection();
            String query;
            if (type.equals("mysql")) {
                // Sintassi MySQL
                query = "INSERT INTO player_languages (uuid, lang) VALUES (?, ?) ON DUPLICATE KEY UPDATE lang = ?";
            } else {
                // Sintassi SQLite
                query = "INSERT INTO player_languages (uuid, lang) VALUES (?, ?) ON CONFLICT(uuid) DO UPDATE SET lang = excluded.lang";
            }

            try (PreparedStatement ps = connection.prepareStatement(query)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, lang);
                if (type.equals("mysql")) ps.setString(3, lang); // MySQL ha bisogno del terzo parametro
                ps.executeUpdate();
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    public String getMostUsedLanguage() {
        String query = "SELECT lang, COUNT(lang) as total FROM player_languages GROUP BY lang ORDER BY total DESC LIMIT 1";
        try (PreparedStatement ps = connection.prepareStatement(query)) {
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                return rs.getString("lang");
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return "en";
    }

    // Restituisce quanti giocatori usano una determinata lingua
    public int getLanguageCount(String lang) {
        String query = "SELECT COUNT(*) FROM player_languages WHERE lang = ?";
        try (PreparedStatement ps = connection.prepareStatement(query)) {
            ps.setString(1, lang);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                return rs.getInt(1);
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return 0;
    }
    public void closeConnection() {
        try {
            if (connection != null && !connection.isClosed()) {
                connection.close();
                langCache.clear();
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }
}