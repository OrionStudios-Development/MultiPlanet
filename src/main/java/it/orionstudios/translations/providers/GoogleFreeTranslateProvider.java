package it.orionstudios.translations.providers;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import it.orionstudios.translations.TranslationProvider;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

public class GoogleFreeTranslateProvider implements TranslationProvider {

    private final HttpClient client = HttpClient.newHttpClient();

    @Override
    public String name() {
        return "google-free";
    }

    @Override
    public String translate(String sourceLang, String targetLang, String text) throws Exception {
        String url =
                "https://translate.googleapis.com/translate_a/single" +
                        "?client=gtx&sl=" + sourceLang +
                        "&tl=" + targetLang +
                        "&dt=t&q=" + URLEncoder.encode(text, StandardCharsets.UTF_8);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        String body = response.body();

        if (body == null || !body.startsWith("[")) {
            throw new RuntimeException("Invalid Google response: " + body);
        }

        JsonArray arr = JsonParser.parseString(body).getAsJsonArray();
        StringBuilder result = new StringBuilder();
        JsonArray sentences = arr.get(0).getAsJsonArray();

        for (int i = 0; i < sentences.size(); i++) {
            JsonArray part = sentences.get(i).getAsJsonArray();
            result.append(part.get(0).getAsString());
        }

        return result.toString();
    }
}