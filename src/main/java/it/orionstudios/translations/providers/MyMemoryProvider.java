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
import java.time.Duration;

public class MyMemoryProvider implements TranslationProvider {

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Override
    public String name() {
        return "mymemory";
    }

    @Override
    public String translate(String sourceLang, String targetLang, String text) throws Exception {
        if (text == null || text.isBlank()) return text;

        String email = MultiPlanet.getInstance().getConfig().getString("translator.email", "");

        String langPair = sourceLang + "|" + targetLang;

        StringBuilder urlBuilder = new StringBuilder("https://api.mymemory.translated.net/get");
        urlBuilder.append("?q=").append(URLEncoder.encode(text, StandardCharsets.UTF_8));
        urlBuilder.append("&langpair=").append(URLEncoder.encode(langPair, StandardCharsets.UTF_8));

        if (!email.isEmpty()) {
            urlBuilder.append("&de=").append(URLEncoder.encode(email, StandardCharsets.UTF_8));
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(urlBuilder.toString()))
                .header("User-Agent", "MultiPlanet-Translator/1.0")
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) return text;

        JsonObject obj = JsonParser.parseString(response.body()).getAsJsonObject();
        return obj.getAsJsonObject("responseData").get("translatedText").getAsString();
    }
}