package it.orionstudios.extensions.api;

import java.util.concurrent.CompletableFuture;

/** Transform an asset payload. Return the original payload unchanged when not applicable. */
@FunctionalInterface
public interface AssetProcessor {
    CompletableFuture<byte[]> process(AssetContext context, byte[] input);
}
