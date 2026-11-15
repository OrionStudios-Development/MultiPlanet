package it.orionstudios.extensions.api.events;

import java.util.UUID;
public record ResourcePackRequestEvent(String extensionId, String packId, String url, String sha1) implements MultiPlanetEvent {}
