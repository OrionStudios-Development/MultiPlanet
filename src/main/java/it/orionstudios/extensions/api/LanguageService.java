package it.orionstudios.extensions.api;
import java.util.UUID;
public interface LanguageService {
    String getLanguage(UUID playerId);
    void setLanguage(UUID playerId, String language);
}
