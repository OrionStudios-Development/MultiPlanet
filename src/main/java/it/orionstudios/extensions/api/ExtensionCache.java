package it.orionstudios.extensions.api;

import java.util.Set;

/** Persistent key/value storage namespaced to the owning extension. Values should be JSON or text. */
public interface ExtensionCache {
    String get(String key);
    void put(String key, String value);
    void put(String key, String value, long ttlSeconds);
    boolean remove(String key);
    void clear();
    Set<String> keys();
}
