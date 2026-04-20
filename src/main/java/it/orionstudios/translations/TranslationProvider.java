package it.orionstudios.translations;

public interface TranslationProvider {
    String name();
    String translate(String sourceLang, String targetLang, String text) throws Exception;
}