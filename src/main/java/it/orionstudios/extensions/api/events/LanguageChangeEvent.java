package it.orionstudios.extensions.api.events;
import java.util.UUID;
public record LanguageChangeEvent(UUID playerId, String previousLanguage, String newLanguage) implements MultiPlanetEvent {}
