package it.orionstudios.translations.providers;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.orionstudios.MultiPlanet;
import it.orionstudios.translations.TranslationProvider;
import it.orionstudios.utils.HttpClients;
import okhttp3.*;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;

public class MyMemoryProvider implements TranslationProvider {

    private final OkHttpClient client;

    public MyMemoryProvider() {
        this.client = HttpClients.shared();
    }

    @Override
    public String name() { return "mymemory"; }

    @Override
    public CompletableFuture<String> translate(String sourceLang, String targetLang, String text) {
        CompletableFuture<String> future = new CompletableFuture<>();

        String email = MultiPlanet.getInstance().getConfig().getString("translation.email", "");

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
                    JsonObject obj = JsonParser.parseString(r.body().string()).getAsJsonObject();
                    future.complete(obj.getAsJsonObject("responseData").get("translatedText").getAsString());
                } catch (Exception e) {
                    future.completeExceptionally(e);
                }
            }
        });

        return future;
    }
}