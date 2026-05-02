package it.orionstudios.translations.providers;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.orionstudios.translations.TranslationProvider;
import okhttp3.*;

import java.util.concurrent.TimeUnit;

public class LibreTranslateFreeProvider implements TranslationProvider {

    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build();

    @Override
    public String name() { return "libretranslate-free"; }

    @Override
    public String translate(String sourceLang, String targetLang, String text) throws Exception {
        FormBody formBody = new FormBody.Builder()
                .add("q", text)
                .add("source", sourceLang.equalsIgnoreCase("auto") ? "auto" : sourceLang)
                .add("target", targetLang)
                .add("format", "text")
                .build();

        Request request = new Request.Builder()
                .url("https://libretranslate.de/translate")
                .header("User-Agent", "Mozilla/5.0 (MultiPlanet-Translator)")
                .post(formBody)
                .build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) return text;
            JsonObject json = JsonParser.parseString(response.body().string()).getAsJsonObject();
            return json.get("translatedText").getAsString();
        }
    }
}