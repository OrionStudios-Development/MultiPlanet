package it.orionstudios.translations.providers;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.orionstudios.translations.TranslationProvider;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

public class LibreTranslateFreeProvider implements TranslationProvider {

    @Override
    public String name() { return "libretranslate-free"; }

    @Override
    public String translate(String sourceLang, String targetLang, String text) throws Exception {
        // Prepariamo i dati per il form-urlencoded
        Map<String, String> formData = new HashMap<>();
        formData.put("q", text);
        formData.put("source", sourceLang.equalsIgnoreCase("auto") ? "auto" : sourceLang);
        formData.put("target", targetLang);
        formData.put("format", "text");

        String requestBody = formData.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://libretranslate.de/translate"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("User-Agent", "Mozilla/5.0 (MultiPlanet-Translator)")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            return json.get("translatedText").getAsString();
        }
        return text;
    }
}