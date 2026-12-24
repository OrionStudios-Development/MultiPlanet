package it.orionstudios.extensions.api;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/** A language exposed by MultiPlanet or an extension. Codes use lowercase BCP-47 form. */
public record LanguageDefinition(String code, String displayName, String nativeName) {
    private static final Pattern CODE = Pattern.compile("[a-z]{2,3}(?:-[a-z0-9]{2,8})*");

    public LanguageDefinition {
        Objects.requireNonNull(code, "code");
        code = code.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        if (!CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("Invalid language code: " + code + ". Use a lowercase BCP-47 code, e.g. pt-br or zh-cn.");
        }
        if (displayName == null || displayName.isBlank()) throw new IllegalArgumentException("Display name cannot be empty");
        if (nativeName == null || nativeName.isBlank()) throw new IllegalArgumentException("Native name cannot be empty");
        displayName = displayName.trim();
        nativeName = nativeName.trim();
    }
}
