package it.orionstudios.translations.providers;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.orionstudios.MultiPlanet;
import it.orionstudios.translations.TranslationProvider;
import okhttp3.*;

import java.util.concurrent.TimeUnit;

public class MyMemoryProvider implements TranslationProvider {

    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build();

    @Override
    public String name() { return "mymemory"; }

    @Override
    public String translate(String sourceLang, String targetLang, String text) throws Exception {
        String email = MultiPlanet.getInstance().getConfig().getString("translator.email", "");

        HttpUrl url = HttpUrl.parse("https://api.mymemory.translated.net/get").newBuilder()
                .addQueryParameter("q", text)
                .addQueryParameter("langpair", sourceLang + "|" + targetLang)
                .addQueryParameter("de", email)
                .build();

        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", "MultiPlanet-Translator/1.0")
                .get()
                .build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) return text;
            JsonObject obj = JsonParser.parseString(response.body().string()).getAsJsonObject();
            return obj.getAsJsonObject("responseData").get("translatedText").getAsString();
        }
    }
}