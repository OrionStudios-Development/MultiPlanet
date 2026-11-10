package it.orionstudios.extensions.internal;
import java.util.List;
public record ExtensionDescriptor(String id, String name, String version, String apiVersion, String main, List<String> dependencies) {}
