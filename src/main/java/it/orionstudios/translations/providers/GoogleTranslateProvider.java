package it.orionstudios.translations.providers;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.orionstudios.MultiPlanet;
import it.orionstudios.translations.TranslationProvider;
import okhttp3.*;

import java.util.concurrent.TimeUnit;

public class GoogleTranslateProvider implements TranslationProvider {

    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build();

    @Override
    public String name() { return "google"; }

    @Override
    public String translate(String sourceLang, String targetLang, String text) throws Exception {
        String apiKey = MultiPlanet.getInstance().getConfig().getString("translator.api-key", "");
        if (apiKey.isEmpty()) return text;

        HttpUrl url = HttpUrl.parse("https://translation.googleapis.com/language/translate/v2")
                .newBuilder()
                .addQueryParameter("key", apiKey)
                .build();

        JsonObject jsonBody = new JsonObject();
        jsonBody.addProperty("q", text);
        jsonBody.addProperty("target", targetLang);
        if (!sourceLang.equalsIgnoreCase("auto")) {
            jsonBody.addProperty("source", sourceLang);
        }
        jsonBody.addProperty("format", "text");

        RequestBody body = RequestBody.create(jsonBody.toString(), MediaType.get("application/json; charset=utf-8"));
        Request request = new Request.Builder()
                .url(url)
                .post(body)
                .build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) return text;

            String responseData = response.body().string();
            JsonObject json = JsonParser.parseString(responseData).getAsJsonObject();
            JsonArray translations = json.getAsJsonObject("data").getAsJsonArray("translations");
            return translations.get(0).getAsJsonObject().get("translatedText").getAsString();
        }
    }
}