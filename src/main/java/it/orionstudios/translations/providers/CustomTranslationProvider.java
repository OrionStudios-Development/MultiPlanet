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

public class CustomTranslationProvider implements TranslationProvider {

    @Override
    public String name() { return "custom"; }

    @Override
    public String translate(String sourceLang, String targetLang, String text) throws Exception {
        String customUrl = MultiPlanet.getInstance().getConfig().getString("translator.custom-url", "");
        String apiKey = MultiPlanet.getInstance().getConfig().getString("translator.api-key", "");

        if (customUrl.isEmpty()) {
            MultiPlanet.getInstance().logDebug("Custom URL is empty! Translation skipped.");
            return text;
        }

        Map<String, String> data = new HashMap<>();
        data.put("q", text);
        data.put("source", sourceLang.equalsIgnoreCase("auto") ? "auto" : sourceLang);
        data.put("target", targetLang);
        data.put("format", "text");
        if (!apiKey.isEmpty()) data.put("api_key", apiKey);

        String form = data.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(10))
                .build();

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(customUrl))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            return json.get("translatedText").getAsString();
        }

        return text;
    }
}