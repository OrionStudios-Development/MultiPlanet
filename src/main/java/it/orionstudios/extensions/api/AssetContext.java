package it.orionstudios.extensions.api;

/** Metadata supplied to an asset transformation processor. */
public record AssetContext(String extensionId, String assetType, String resourceName) {}
