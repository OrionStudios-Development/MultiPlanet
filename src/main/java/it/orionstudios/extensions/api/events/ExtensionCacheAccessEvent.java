package it.orionstudios.extensions.api.events;

import java.util.UUID;

/** Immutable event emitted by MultiPlanet or an extension integration. */
public record ExtensionCacheAccessEvent(String extensionId, String operation, String key, boolean hit) implements MultiPlanetEvent {}
