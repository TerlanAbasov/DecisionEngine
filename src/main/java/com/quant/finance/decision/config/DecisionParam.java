package com.quant.finance.decision.config;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.scheduling.support.CronExpression;

/**
 * The parameters DecisionEngine reads from the {@code app_param} table (scope DECISION). Each is a field of
 * {@link ApplicationProperties}: a row's value is written into that field, so the code that reads the setting picks
 * it up without a restart; without a row the field keeps the value it had at startup (application-*.yml or the
 * built-in default). Secrets, {@code telegram.enabled} (whether the bot exists at all) and {@code alpaca.timeframe}
 * (cached bars of other timeframes are dropped at startup) stay in configuration.
 */
public enum DecisionParam {
    BACKTEST_THREADS(
            "backtest.threads",
            Kind.INT,
            "1",
            "200",
            "Parallel backtest workers (run-all, optimiser, ensemble); running backtests keep going",
            p -> String.valueOf(p.getBacktest().getThreads()),
            (p, v) -> p.getBacktest().setThreads(Integer.parseInt(v))),
    BACKTEST_TRACE_PER_SYMBOL(
            "backtest.tracePerSymbol",
            Kind.BOOL,
            null,
            null,
            "One log line per strategy and stock during a backtest (off for big sweeps)",
            p -> String.valueOf(p.getBacktest().isTracePerSymbol()),
            (p, v) -> p.getBacktest().setTracePerSymbol(Boolean.parseBoolean(v))),
    BACKTEST_RUN_ALL_MAX_DAYS(
            "backtest.runAllMaxDays",
            Kind.INT,
            "1",
            "5000",
            "Longest look-back of a run-all or batch backtest, in days (guards the heap on minute bars)",
            p -> String.valueOf(p.getBacktest().getRunAllMaxDays()),
            (p, v) -> p.getBacktest().setRunAllMaxDays(Integer.parseInt(v))),
    DATA_FRESH_DAYS(
            "data.freshDays",
            Kind.INT,
            "1",
            "60",
            "A symbol counts as fresh when its newest cached bar is at most this many days old",
            p -> String.valueOf(p.getData().getFreshDays()),
            (p, v) -> p.getData().setFreshDays(Long.parseLong(v))),
    DATA_HISTORY_YEARS(
            "data.historyYears",
            Kind.DECIMAL,
            "0.1",
            "30",
            "Years of history downloaded for a symbol with nothing cached",
            p -> BigDecimal.valueOf(p.getDefaultHistoryYears())
                    .stripTrailingZeros()
                    .toPlainString(),
            (p, v) -> p.setDefaultHistoryYears(Double.parseDouble(v))),
    ALPACA_FEED(
            "alpaca.feed",
            Kind.CHOICE,
            null,
            null,
            "Alpaca's data feed: iex (free), sip (paid subscription) or delayed_sip",
            p -> p.getAlpaca().getFeed(),
            (p, v) -> p.getAlpaca().setFeed(v)),
    AUTOTRADE_TICK_INTERVAL(
            "autotrade.tickInterval",
            Kind.DURATION,
            "5s",
            "10m",
            "How often auto-trading and the signal watch look for new bars",
            p -> DecisionParam.format(Duration.ofSeconds(p.getAutotrade().getTickSeconds())),
            (p, v) -> p.getAutotrade()
                    .setTickSeconds((int) DurationStyle.detectAndParse(v).toSeconds())),
    TELEGRAM_CHAT_ID(
            "telegram.chatId",
            Kind.CHAT_ID,
            null,
            null,
            "The chat DecisionEngine's notifications go to (a group's id is negative)",
            p -> p.getTelegram().getNotifyChatId(),
            (p, v) -> p.getTelegram().setNotifyChatId(v)),
    TELEGRAM_BOT_USERNAME(
            "telegram.botUsername",
            Kind.USERNAME,
            null,
            null,
            "The bot's username without the @, for link instructions and /command@ThisBot in groups",
            p -> p.getTelegram().getBotUsername(),
            (p, v) -> p.getTelegram().setBotUsername(v)),
    TELEGRAM_DAILY_SUMMARY_TIME(
            "telegram.dailySummaryTime",
            Kind.CRON,
            null,
            null,
            "When the daily summary goes out: a cron of second minute hour day month weekday",
            p -> p.getTelegram().getDailySummaryCron(),
            (p, v) -> p.getTelegram().setDailySummaryCron(v)),
    TELEGRAM_DAILY_SUMMARY_ZONE(
            "telegram.dailySummaryZone",
            Kind.ZONE,
            null,
            null,
            "Time zone of the daily summary time, also used for times in bot replies",
            p -> p.getTelegram().getDailySummaryZone(),
            (p, v) -> p.getTelegram().setDailySummaryZone(v)),
    TELEGRAM_NOTIFICATIONS_ENABLED(
            "telegram.notificationsEnabled",
            Kind.BOOL,
            null,
            null,
            "Off: no notifications are sent; the bot still answers commands",
            p -> String.valueOf(p.getTelegram().isNotificationsEnabled()),
            (p, v) -> p.getTelegram().setNotificationsEnabled(Boolean.parseBoolean(v)));

    /** How a value is written and checked. */
    public enum Kind {
        INT,
        DECIMAL,
        BOOL,
        DURATION,
        CHOICE,
        CHAT_ID,
        USERNAME,
        CRON,
        ZONE
    }

    private static final Set<String> FEEDS = Set.of("iex", "sip", "delayed_sip");

    private final String key;
    private final Kind kind;
    private final String min;
    private final String max;
    private final String description;
    private final Function<ApplicationProperties, String> reader;
    private final BiConsumer<ApplicationProperties, String> writer;

    DecisionParam(
            String key,
            Kind kind,
            String min,
            String max,
            String description,
            Function<ApplicationProperties, String> reader,
            BiConsumer<ApplicationProperties, String> writer) {
        this.key = key;
        this.kind = kind;
        this.min = min;
        this.max = max;
        this.description = description;
        this.reader = reader;
        this.writer = writer;
    }

    public String key() {
        return key;
    }

    public Kind kind() {
        return kind;
    }

    public String min() {
        return min;
    }

    public String max() {
        return max;
    }

    public String description() {
        return description;
    }

    public static Optional<DecisionParam> byKey(String key) {
        return Arrays.stream(values()).filter(param -> param.key.equals(key)).findFirst();
    }

    /** The setting's current value in {@code properties}, written the way {@link #normalize} writes it. */
    public String read(ApplicationProperties properties) {
        String value = reader.apply(properties);
        return value == null ? "" : value;
    }

    /** Puts {@code value} (already {@link #normalize normalized}) into {@code properties}. */
    public void write(ApplicationProperties properties, String value) {
        writer.accept(properties, value);
    }

    /**
     * {@code value} checked and written the usual way ("15 s" becomes "15s", "TRUE" becomes "true").
     *
     * @throws IllegalArgumentException with a sentence for the user when it is not valid
     */
    public String normalize(String value) {
        String text = value == null ? "" : value.trim();
        return switch (kind) {
            case INT -> {
                long number = parse(text, Long::parseLong, "a whole number");
                if (number < Long.parseLong(min) || number > Long.parseLong(max)) {
                    throw outOfRange(text);
                }
                yield String.valueOf(number);
            }
            case DECIMAL -> {
                BigDecimal number = parse(text, BigDecimal::new, "a number");
                if (number.compareTo(new BigDecimal(min)) < 0 || number.compareTo(new BigDecimal(max)) > 0) {
                    throw outOfRange(text);
                }
                yield number.stripTrailingZeros().toPlainString();
            }
            case BOOL -> {
                if (!"true".equalsIgnoreCase(text) && !"false".equalsIgnoreCase(text)) {
                    throw new IllegalArgumentException(key + " must be true or false, not '" + text + "'");
                }
                yield text.toLowerCase(java.util.Locale.ROOT);
            }
            case DURATION -> {
                Duration duration =
                        parse(text.replace(" ", ""), DurationStyle::detectAndParse, "a duration such as 30s or 1m");
                if (duration.toMillis() % 1000 != 0) {
                    throw new IllegalArgumentException(key + " must be whole seconds, not " + text);
                }
                if (duration.compareTo(DurationStyle.detectAndParse(min)) < 0
                        || duration.compareTo(DurationStyle.detectAndParse(max)) > 0) {
                    throw outOfRange(text);
                }
                yield format(duration);
            }
            case CHOICE -> {
                String feed = text.toLowerCase(java.util.Locale.ROOT);
                if (!FEEDS.contains(feed)) {
                    throw new IllegalArgumentException(key + " must be iex, sip or delayed_sip, not '" + text + "'");
                }
                yield feed;
            }
            case CHAT_ID -> {
                if (!text.matches("-?\\d{1,20}|@[A-Za-z0-9_]{5,32}")) {
                    throw new IllegalArgumentException(
                            key + " must be a Telegram chat id (digits, - for a group) or @channelname, not '" + text
                                    + "'");
                }
                yield text;
            }
            case USERNAME -> {
                String name = text.startsWith("@") ? text.substring(1) : text;
                if (!name.matches("[A-Za-z0-9_]{5,32}")) {
                    throw new IllegalArgumentException(
                            key + " must be a bot username of 5 to 32 letters, digits or _, not '" + text + "'");
                }
                yield name;
            }
            case CRON -> {
                if (!CronExpression.isValidExpression(text)) {
                    throw new IllegalArgumentException(key
                            + " must be a cron of six fields (second minute hour day month weekday), e.g."
                            + " 0 30 16 * * MON-FRI, not '" + text + "'");
                }
                yield text.replaceAll("\\s+", " ");
            }
            case ZONE -> {
                try {
                    yield ZoneId.of(text).getId();
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException(
                            key + " must be a time zone such as America/New_York or Asia/Baku, not '" + text + "'");
                }
            }
        };
    }

    private IllegalArgumentException outOfRange(String text) {
        return new IllegalArgumentException(key + " must be from " + min + " to " + max + ", not " + text);
    }

    private <T> T parse(String text, Function<String, T> parser, String what) {
        try {
            return parser.apply(text);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(key + " must be " + what + ", not '" + text + "'");
        }
    }

    /** The shortest exact form: 30s, 2m, 1h. */
    static String format(Duration duration) {
        long seconds = duration.toSeconds();
        if (seconds > 0 && seconds % 3600 == 0) {
            return seconds / 3600 + "h";
        }
        if (seconds > 0 && seconds % 60 == 0) {
            return seconds / 60 + "m";
        }
        return seconds + "s";
    }
}
