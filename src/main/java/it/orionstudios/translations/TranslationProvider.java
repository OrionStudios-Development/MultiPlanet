package it.orionstudios.translations;

import java.util.concurrent.CompletableFuture;

public interface TranslationProvider {
    String name();
    CompletableFuture<String> translate(String sourceLang, String targetLang, String text) throws Exception;
}