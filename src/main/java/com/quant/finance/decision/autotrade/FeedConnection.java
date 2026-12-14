package com.quant.finance.decision.autotrade;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Supplier;

/** One connection to ExecutionEngine's live bar stream ({@code GET /api/v1/market-data/stream}). */
class FeedConnection {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);

    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    private final Supplier<String> baseUrl;
    private final Supplier<String> token;
    private volatile InputStream open;

    FeedConnection(Supplier<String> baseUrl, Supplier<String> token) {
        this.baseUrl = baseUrl;
        this.token = token;
    }

    /**
     * Connects (sending {@code lastEventId} so missed events are replayed) and feeds every line to {@code parser}
     * until the stream ends or {@link #close()} is called.
     *
     * @param onOpen called once the stream answered 200
     */
    void run(String lastEventId, SseParser parser, Runnable onOpen) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl.get() + "/api/v1/market-data/stream"))
                .header("Accept", "text/event-stream")
                .header("Authorization", "Bearer " + token.get())
                .GET();
        if (lastEventId != null) {
            request.header("Last-Event-ID", lastEventId);
        }
        HttpResponse<InputStream> response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream body = response.body()) {
            if (response.statusCode() != 200) {
                throw new IOException("ExecutionEngine answered " + response.statusCode() + " on the live bar stream: "
                        + new String(body.readNBytes(300), StandardCharsets.UTF_8));
            }
            open = body;
            onOpen.run();
            BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                parser.line(line);
            }
        } finally {
            open = null;
        }
    }

    /** Ends the current connection (the reading thread sees the stream end or fail). */
    void close() {
        InputStream stream = open;
        if (stream != null) {
            try {
                stream.close();
            } catch (IOException ignored) {
                // closing is all that was wanted
            }
        }
    }
}
