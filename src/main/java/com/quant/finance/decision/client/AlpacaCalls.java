package com.quant.finance.decision.client;

import com.quant.finance.decision.error.AlpacaApiException;
import feign.FeignException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** How {@link AlpacaClient} is called: failures become {@link AlpacaApiException}; reads are retried. */
public final class AlpacaCalls {
    private AlpacaCalls() {}

    private static final int READ_ATTEMPTS = 3;

    /** Told about every call that finally failed (after retries); set once at startup to publish {@code AlpacaErrorEvent}s. */
    private static volatile Consumer<AlpacaApiException> failureListener = e -> {};

    public static void onFailure(Consumer<AlpacaApiException> listener) {
        failureListener = listener == null ? e -> {} : listener;
    }

    /** A read, retried on rate limits, server errors and network failures. */
    public static <T> T read(Supplier<T> call) {
        AlpacaApiException last = null;
        for (int attempt = 1; attempt <= READ_ATTEMPTS; attempt++) {
            try {
                return once(call);
            } catch (AlpacaApiException e) {
                last = e;
                if (!e.transientFailure() || attempt == READ_ATTEMPTS) {
                    report(e);
                    throw e;
                }
                pause(400L * attempt);
            }
        }
        throw last;
    }

    private static <T> T once(Supplier<T> call) {
        try {
            return call.get();
        } catch (FeignException e) {
            throw translate(e);
        }
    }

    /** Feign reports "no answer" (timeout, refused connection) and undecodable bodies as FeignException with no HTTP error status. */
    private static AlpacaApiException translate(FeignException exception) {
        int status = exception.status();
        return status >= 400
                ? new AlpacaApiException(status, exception.getMessage())
                : new AlpacaApiException("Could not reach Alpaca: " + exception.getMessage(), exception);
    }

    private static void report(AlpacaApiException exception) {
        try {
            failureListener.accept(exception);
        } catch (RuntimeException ignored) {
            // a listener problem must never replace the Alpaca error the caller handles
        }
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
