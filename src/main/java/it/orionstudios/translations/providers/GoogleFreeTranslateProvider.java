package it.orionstudios.translations.providers;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import it.orionstudios.translations.TranslationProvider;
import okhttp3.*;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public class GoogleFreeTranslateProvider implements TranslationProvider {

    private final OkHttpClient client;

    public GoogleFreeTranslateProvider() {
        Dispatcher dispatcher = new Dispatcher();
        dispatcher.setMaxRequestsPerHost(20);
        dispatcher.setMaxRequests(64);

        this.client = new OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .build();
    }

    @Override
    public String name() { return "google-free"; }

    @Override
    public CompletableFuture<String> translate(String sourceLang, String targetLang, String text) {
        CompletableFuture<String> future = new CompletableFuture<>();
        String url;
        try {
            url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl="
                    + sourceLang + "&tl=" + targetLang + "&dt=t&q=" + java.net.URLEncoder.encode(text, "UTF-8");
        } catch (Exception e) {
            future.completeExceptionally(e);
            return future;
        }

        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Referer", "https://translate.google.com/")
                .build();

        client.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                future.completeExceptionally(e);
            }

            @Override
            public void onResponse(Call call, Response response) {
                try (Response r = response) {
                    if (!r.isSuccessful()) {
                        future.completeExceptionally(new RuntimeException("Unexpected code " + r));
                        return;
                    }
                    String body = r.body().string();
                    JsonArray arr = JsonParser.parseString(body).getAsJsonArray();
                    JsonArray sentences = arr.get(0).getAsJsonArray();
                    StringBuilder result = new StringBuilder();
                    for (int i = 0; i < sentences.size(); i++) {
                        result.append(sentences.get(i).getAsJsonArray().get(0).getAsString());
                    }
                    future.complete(result.toString());
                } catch (Exception e) {
                    future.completeExceptionally(e);
                }
            }
        });

        return future;
    }
}