package it.orionstudios.translations.providers;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.orionstudios.translations.TranslationProvider;
import okhttp3.*;

public class OrionCloudProvider implements TranslationProvider {
    private final OkHttpClient client = new OkHttpClient();

    @Override
    public String name() { return "orioncloud"; }

    @Override
    public String translate(String source, String target, String text) throws Exception {
        JsonObject json = new JsonObject();
        json.addProperty("text", text);
        json.addProperty("source", source);
        json.addProperty("target", target);

        RequestBody body = RequestBody.create(json.toString(), MediaType.get("application/json; charset=utf-8"));
        Request request = new Request.Builder()
                .url("https://api.orionstudios.it/translate")
                .post(body)
                .build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) return text;
            JsonObject res = JsonParser.parseString(response.body().string()).getAsJsonObject();
            return res.get("translated").getAsString();
        }
    }
}