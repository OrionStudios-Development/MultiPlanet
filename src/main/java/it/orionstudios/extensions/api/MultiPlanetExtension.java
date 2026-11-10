package it.orionstudios.extensions.api;
public interface MultiPlanetExtension {
    void onEnable(ExtensionContext context) throws Exception;
    default void onDisable() throws Exception {}
}
