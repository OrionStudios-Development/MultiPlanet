package it.orionstudios.extensions.api.events;

import java.util.UUID;
public record TranslationFailedEvent(UUID playerId, String sourceLanguage, String targetLanguage, String sourceText, String reason) implements MultiPlanetEvent {}
