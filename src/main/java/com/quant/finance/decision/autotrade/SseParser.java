package com.quant.finance.decision.autotrade;

import java.util.function.Consumer;

/**
 * Reads a server-sent event stream line by line: {@code id:}, {@code event:} and {@code data:} fields make an event,
 * a blank line ends it, a line starting with ':' is a comment (ExecutionEngine's heartbeat). Not thread-safe.
 */
final class SseParser {

    /** One event; {@code name} is "message" when the stream gave none. */
    record Event(String id, String name, String data) {}

    private final Consumer<Event> events;
    private final Runnable comments;
    private String id;
    private String name;
    private StringBuilder data;

    SseParser(Consumer<Event> events, Runnable comments) {
        this.events = events;
        this.comments = comments;
    }

    void line(String line) {
        if (line.isEmpty()) {
            dispatch();
            return;
        }
        if (line.startsWith(":")) {
            comments.run();
            return;
        }
        int colon = line.indexOf(':');
        String field = colon < 0 ? line : line.substring(0, colon);
        String value = colon < 0 ? "" : line.substring(colon + 1);
        if (value.startsWith(" ")) {
            value = value.substring(1);
        }
        switch (field) {
            case "id" -> id = value;
            case "event" -> name = value;
            case "data" -> {
                if (data == null) {
                    data = new StringBuilder(value);
                } else {
                    data.append('\n').append(value);
                }
            }
            default -> {
                // retry and unknown fields are not used
            }
        }
    }

    private void dispatch() {
        if (data != null || name != null) {
            events.accept(new Event(id, name == null ? "message" : name, data == null ? "" : data.toString()));
        }
        id = null;
        name = null;
        data = null;
    }
}
