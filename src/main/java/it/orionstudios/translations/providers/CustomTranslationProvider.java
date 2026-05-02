package it.orionstudios.translations.providers;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.orionstudios.MultiPlanet;
import it.orionstudios.translations.TranslationProvider;
import okhttp3.*;

import java.util.concurrent.TimeUnit;

public class CustomTranslationProvider implements TranslationProvider {

    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build();

    @Override
    public String name() { return "custom"; }

    @Override
    public String translate(String sourceLang, String targetLang, String text) throws Exception {
        String customUrl = MultiPlanet.getInstance().getConfig().getString("translator.custom-url", "");
        String apiKey = MultiPlanet.getInstance().getConfig().getString("translator.api-key", "");

        if (customUrl.isEmpty()) return text;

        FormBody.Builder formBuilder = new FormBody.Builder()
                .add("q", text)
                .add("source", sourceLang.equalsIgnoreCase("auto") ? "auto" : sourceLang)
                .add("target", targetLang)
                .add("format", "text");

        if (!apiKey.isEmpty()) formBuilder.add("api_key", apiKey);

        Request request = new Request.Builder()
                .url(customUrl)
                .post(formBuilder.build())
                .build();

        try (Response response = client.newCall(request).execute()) {
            if (response.isSuccessful()) {
                JsonObject json = JsonParser.parseString(response.body().string()).getAsJsonObject();
                return json.get("translatedText").getAsString();
            }
        }
        return text;
    }
}