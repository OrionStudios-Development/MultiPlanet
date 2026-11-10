package it.orionstudios.extensions.api;
import java.util.Set;
public interface ProtectionService {
    void registerTerms(Set<String> terms);
    void unregisterTerms(Set<String> terms);
    Set<String> registeredTerms();
}
