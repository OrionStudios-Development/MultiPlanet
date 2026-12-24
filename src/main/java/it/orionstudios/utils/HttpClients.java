package it.orionstudios.utils;

import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;

import java.util.concurrent.TimeUnit;

/**
 * One OkHttp client for the whole plugin.
 *
 * <p>Every provider used to build its own client, so each enable leaked a dispatcher thread pool
 * and a connection pool that nothing ever closed. Sharing a single instance also lets connections
 * be reused across providers, and {@link #shutdown()} actually releases the threads.</p>
 */
public final class HttpClients {

    private static OkHttpClient shared;

    private HttpClients() {
    }

    public static synchronized OkHttpClient shared() {
        if (shared == null) {
            Dispatcher dispatcher = new Dispatcher();
            dispatcher.setMaxRequestsPerHost(20);
            dispatcher.setMaxRequests(64);

            shared = new OkHttpClient.Builder()
                    .dispatcher(dispatcher)
                    .connectTimeout(3, TimeUnit.SECONDS)
                    .readTimeout(4, TimeUnit.SECONDS)
                    .callTimeout(8, TimeUnit.SECONDS)
                    .retryOnConnectionFailure(true)
                    .build();
        }
        return shared;
    }

    public static synchronized void shutdown() {
        OkHttpClient client = shared;
        shared = null;
        if (client == null) return;

        try {
            client.dispatcher().cancelAll();
            client.dispatcher().executorService().shutdown();
            client.connectionPool().evictAll();
            if (client.cache() != null) client.cache().close();
        } catch (Exception ignored) {
            // nothing useful can be done while the server is shutting down
        }
    }
}
