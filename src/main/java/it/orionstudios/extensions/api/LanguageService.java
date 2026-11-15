package it.orionstudios.extensions.api;

import java.util.UUID;
import java.util.Collection;
import java.util.Optional;

public interface LanguageService {

    String getLanguage(UUID playerId);

    void setLanguage(UUID playerId, String language);

    default void registerLanguage(LanguageDefinition language) {
        throw new UnsupportedOperationException(
                "Dynamic language registration is not supported"
        );
    }

    default void unregisterLanguage(String code) {
        throw new UnsupportedOperationException(
                "Dynamic language registration is not supported"
        );
    }

    default Optional<LanguageDefinition> getLanguageDefinition(String code) {
        return Optional.empty();
    }

    default Collection<LanguageDefinition> getRegisteredLanguages() {
        return java.util.List.of();
    }

    default boolean isLanguageRegistered(String code) {
        return getLanguageDefinition(code).isPresent();
    }
}