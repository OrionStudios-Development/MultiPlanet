package it.orionstudios.extensions.api.events;
public record ServerShutdownEvent(long timestamp) implements MultiPlanetEvent {}
