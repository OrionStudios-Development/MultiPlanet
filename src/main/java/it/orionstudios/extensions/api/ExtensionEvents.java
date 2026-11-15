package it.orionstudios.extensions.api;
import it.orionstudios.extensions.api.events.LanguageChangeEvent;
import it.orionstudios.extensions.api.events.MultiPlanetEvent;
import java.util.function.Consumer;
public interface ExtensionEvents {
    AutoCloseable onLanguageChange(Consumer<LanguageChangeEvent> listener);
    /** Subscribe to any built-in or extension-defined MultiPlanetEvent. */
    <E extends MultiPlanetEvent> AutoCloseable subscribe(Class<E> eventType, Consumer<E> listener);
    void publish(MultiPlanetEvent event);
    AutoCloseable subscribe(String topic, Consumer<java.util.Map<String, String>> listener);
    void publish(String topic, java.util.Map<String, String> payload);
}
