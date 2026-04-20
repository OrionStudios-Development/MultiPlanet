package it.orionstudios.translations.providers;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.orionstudios.MultiPlanet;
import it.orionstudios.translations.TranslationProvider;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

public class GoogleTranslateProvider implements TranslationProvider {

    @Override
    public String name() { return "google"; }

    @Override
    public String translate(String sourceLang, String targetLang, String text) throws Exception {
        String apiKey = MultiPlanet.getInstance().getConfig().getString("translator.api-key", "");
        if (apiKey.isEmpty()) return text;

        String url = "https://translation.googleapis.com/language/translate/v2?key=" + apiKey;

        JsonObject body = new JsonObject();
        body.addProperty("q", text);
        body.addProperty("target", targetLang);
        if (!sourceLang.equalsIgnoreCase("auto")) {
            body.addProperty("source", sourceLang);
        }
        body.addProperty("format", "text");

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            JsonArray translations = json.getAsJsonObject("data").getAsJsonArray("translations");
            return translations.get(0).getAsJsonObject().get("translatedText").getAsString();
        }

        MultiPlanet.getInstance().logDebug("Google API Error: " + response.body());
        return text;
    }
}