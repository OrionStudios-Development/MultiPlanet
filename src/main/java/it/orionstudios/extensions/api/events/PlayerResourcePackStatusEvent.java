package it.orionstudios.extensions.api.events;

import java.util.UUID;

/** Immutable event emitted by MultiPlanet or an extension integration. */
public record PlayerResourcePackStatusEvent(UUID playerId, String playerName, String status) implements MultiPlanetEvent {}
