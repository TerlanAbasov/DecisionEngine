package com.quant.finance.decision.autotrade;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SseParserTest {

    private final List<SseParser.Event> events = new ArrayList<>();
    private int comments;
    private final SseParser parser = new SseParser(events::add, () -> comments++);

    private void feed(String... lines) {
        for (String line : lines) {
            parser.line(line);
        }
    }

    @Test
    void fieldsMakeAnEventThatABlankLineEnds() {
        feed("id:k3:7", "event:bar", "data:{\"symbol\":\"AAPL\"}", "");

        assertThat(events).containsExactly(new SseParser.Event("k3:7", "bar", "{\"symbol\":\"AAPL\"}"));
    }

    @Test
    void oneLeadingSpaceIsDroppedAndDataLinesAreJoined() {
        feed("event: reset", "data: first", "data:  second", "");

        assertThat(events).containsExactly(new SseParser.Event(null, "reset", "first\n second"));
    }

    @Test
    void commentsAreHeartbeatsNotEvents() {
        feed(":ping", "", ":ping");

        assertThat(events).isEmpty();
        assertThat(comments).isEqualTo(2);
    }

    @Test
    void eachEventStartsClean() {
        feed("id:1", "event:bar", "data:a", "", "data:b", "");

        assertThat(events)
                .containsExactly(new SseParser.Event("1", "bar", "a"), new SseParser.Event(null, "message", "b"));
    }
}
