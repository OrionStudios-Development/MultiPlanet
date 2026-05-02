package it.orionstudios.analytics;

import it.orionstudios.MultiPlanet;
import org.bukkit.Bukkit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class AnalyticsManager {
    // Statistiche Utenti
    private String lastUser = "Nessuno", lastLang = "N/A";
    private int manualChanges = 0, autoChanges = 0;
    private final Map<String, Integer> playerMsgCount = new ConcurrentHashMap<>();
    private final Map<String, String> playerLangs = new ConcurrentHashMap<>();
    private final Map<String, String> playerDatabase = new ConcurrentHashMap<>();

    // Statistiche Messaggi
    private final AtomicInteger totalChat = new AtomicInteger(0);
    private final AtomicInteger translatedChat = new AtomicInteger(0);
    private final AtomicInteger missedChat = new AtomicInteger(0);

    // Categorie e Cache
    private final Map<String, Integer> categories = new ConcurrentHashMap<>(Map.of("chat", 0, "gui", 0, "holograms", 0));
    private int l1 = 0, l2 = 0, l3 = 0;

    // Errori
    private final List<String> errorLog = Collections.synchronizedList(new ArrayList<>());

    public void logJoin(String name, String lang, boolean auto) {
        this.lastUser = name; this.lastLang = lang;
        if (auto) autoChanges++; else manualChanges++;
        playerDatabase.put(name.toLowerCase(), lang);
    }

    public void logMessage(String name, String lang, String cat, boolean success, boolean fromCache, int cacheLevel) {
        if (cat.equalsIgnoreCase("CHAT")) totalChat.incrementAndGet();

        if (!success) {
            missedChat.incrementAndGet();
            return;
        }

        if (cat.equalsIgnoreCase("CHAT")) translatedChat.incrementAndGet();
        categories.merge(cat.toLowerCase(), 1, Integer::sum);
        playerMsgCount.merge(name, 1, Integer::sum);
        playerLangs.put(name, lang);

        if (fromCache) {
            if (cacheLevel == 1) l1++;
            else if (cacheLevel == 2) l2++;
            else l3++;
        }
    }

    public void logError(String code, String msg) {
        errorLog.add(0, code + ": " + msg);
        if (errorLog.size() > 20) errorLog.remove(20);
    }

    public Map<String, Object> collect() {
        Map<String, Object> data = new HashMap<>();
        data.put("tps", Bukkit.getTPS()[0]);
        data.put("active_threads", Thread.activeCount());
        data.put("last_user", lastUser);
        data.put("last_lang", lastLang);
        data.put("auto_changes", autoChanges);
        data.put("manual_changes", manualChanges);
        data.put("total_chat_messages", totalChat.get());
        data.put("translated_chat_messages", translatedChat.get());
        data.put("missed_translations", missedChat.get());
        data.put("cache_l1", l1); data.put("cache_l2", l2); data.put("cache_l3", l3);
        data.put("categories", categories);
        data.put("errors", errorLog);
        data.put("peak_hour", java.time.LocalTime.now().getHour());
        String top = playerMsgCount.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse("N/A");
        data.put("top_sender", top);
        data.put("top_sender_count", playerMsgCount.getOrDefault(top, 0));
        data.put("top_sender_lang", playerLangs.getOrDefault(top, "N/A"));
        Map<String, Object> pDb = new HashMap<>();
        playerDatabase.forEach((n, l) -> pDb.put(n, Map.of("lang", l)));
        data.put("player_database", pDb);

        return data;
    }
}