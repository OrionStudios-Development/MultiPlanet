package it.orionstudios.extensions.api.events;

public record ServerReadyEvent(long timestamp) implements MultiPlanetEvent {}
