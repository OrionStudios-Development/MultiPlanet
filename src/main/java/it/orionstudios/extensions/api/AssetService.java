package it.orionstudios.extensions.api;

import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Ordered, extension-contributed pipeline for resource packs, UI assets and other binary/text assets. */
public interface AssetService {
    AutoCloseable registerProcessor(String assetType, int priority, AssetProcessor processor);
    CompletableFuture<byte[]> process(String assetType, String resourceName, byte[] input);
    Set<String> registeredTypes();
}
