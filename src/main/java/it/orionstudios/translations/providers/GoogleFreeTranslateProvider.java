package it.orionstudios.translations.providers;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import it.orionstudios.translations.TranslationProvider;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import java.util.concurrent.TimeUnit;

public class GoogleFreeTranslateProvider implements TranslationProvider {

    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build();

    @Override
    public String name() { return "google-free"; }

    @Override
    public String translate(String sourceLang, String targetLang, String text) throws Exception {
        String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl="
                + sourceLang + "&tl=" + targetLang + "&dt=t&q=" + java.net.URLEncoder.encode(text, "UTF-8");

        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Referer", "https://translate.google.com/")
                .build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) throw new RuntimeException("Unexpected code " + response);

            String body = response.body().string();
            JsonArray arr = JsonParser.parseString(body).getAsJsonArray();
            StringBuilder result = new StringBuilder();
            JsonArray sentences = arr.get(0).getAsJsonArray();

            for (int i = 0; i < sentences.size(); i++) {
                result.append(sentences.get(i).getAsJsonArray().get(0).getAsString());
            }
            return result.toString();
        }
    }
}