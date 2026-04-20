package it.orionstudios.translations.providers;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.orionstudios.MultiPlanet;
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

public class LibreTranslateProvider implements TranslationProvider {

    @Override
    public String name() { return "libretranslate"; }

    @Override
    public String translate(String sourceLang, String targetLang, String text) throws Exception {
        String apiKey = MultiPlanet.getInstance().getConfig().getString("translator.api-key", "");

        Map<String, String> formData = new HashMap<>();
        formData.put("q", text);
        formData.put("source", sourceLang.equalsIgnoreCase("auto") ? "auto" : sourceLang);
        formData.put("target", targetLang);
        formData.put("format", "text");
        if (!apiKey.isEmpty()) formData.put("api_key", apiKey);

        String requestBody = formData.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://libretranslate.com/translate"))
                .header("Content-Type", "application/x-www-form-urlencoded")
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