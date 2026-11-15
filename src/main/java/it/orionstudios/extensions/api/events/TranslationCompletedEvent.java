package it.orionstudios.extensions.api.events;
import java.util.UUID;
public record TranslationCompletedEvent(UUID playerId, String sourceLanguage, String targetLanguage, String originalText, String translatedText) implements MultiPlanetEvent {}
