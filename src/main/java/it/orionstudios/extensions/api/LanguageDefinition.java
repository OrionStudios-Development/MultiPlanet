package it.orionstudios.extensions.api;

public record LanguageDefinition(
        String code,
        String displayName,
        String nativeName
) {
    public LanguageDefinition {
        if (code == null || !code.matches("[a-z]{2}")) {
            throw new IllegalArgumentException("Invalid language code");
        }

        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("Display name cannot be empty");
        }

        if (nativeName == null || nativeName.isBlank()) {
            throw new IllegalArgumentException("Native name cannot be empty");
        }
    }
}