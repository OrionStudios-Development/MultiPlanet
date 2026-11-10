package it.orionstudios.translations.providers;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.orionstudios.MultiPlanet;
import it.orionstudios.translations.TranslationProvider;
import okhttp3.*;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public class GoogleTranslateProvider implements TranslationProvider {

    private final OkHttpClient client;

    public GoogleTranslateProvider() {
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
    public String name() { return "google"; }

    @Override
    public CompletableFuture<String> translate(String sourceLang, String targetLang, String text) {
        CompletableFuture<String> future = new CompletableFuture<>();

        String apiKey = MultiPlanet.getInstance().getConfig().getString("translation.api-key", "");
        if (apiKey.isEmpty()) {
            future.complete(text);
            return future;
        }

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
                    String responseData = r.body().string();
                    JsonObject json = JsonParser.parseString(responseData).getAsJsonObject();
                    JsonArray translations = json.getAsJsonObject("data").getAsJsonArray("translations");
                    future.complete(translations.get(0).getAsJsonObject().get("translatedText").getAsString());
                } catch (Exception e) {
                    future.completeExceptionally(e);
                }
            }
        });

        return future;
    }
}