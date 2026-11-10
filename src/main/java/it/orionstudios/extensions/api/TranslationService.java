package it.orionstudios.extensions.api;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
public interface TranslationService {
    CompletableFuture<String> translate(String sourceLanguage, String targetLanguage, String text);
    CompletableFuture<String> translateForPlayer(UUID playerId, String sourceLanguage, String text);
}
