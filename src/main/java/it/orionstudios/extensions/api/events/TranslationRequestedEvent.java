package it.orionstudios.extensions.api.events;
import java.util.UUID;
public record TranslationRequestedEvent(UUID playerId, String sourceLanguage, String targetLanguage, String originalText) implements MultiPlanetEvent {}
