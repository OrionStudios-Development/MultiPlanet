package it.orionstudios.extensions.api;
import java.util.function.Consumer;
import it.orionstudios.extensions.api.events.LanguageChangeEvent;
public interface ExtensionEvents {
    AutoCloseable onLanguageChange(Consumer<LanguageChangeEvent> listener);
}
