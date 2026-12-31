package com.quant.finance.decision.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Getter
@Setter
/**
 * The application.* settings. The volatile fields can also be set at runtime from app_param (see {@link DecisionParam}
 * and {@code ParamService}), so read them each time they are used rather than once.
 */
@ConfigurationProperties(prefix = "application")
@Configuration
public class ApplicationProperties {

    private final Backtest backtest = new Backtest();
    private final Data data = new Data();
    private final Alpaca alpaca = new Alpaca();
    private final Yahoo yahoo = new Yahoo();
    private final ExecutionEngine executionEngine = new ExecutionEngine();
    private final Autotrade autotrade = new Autotrade();
    private final Security security = new Security();
    private final Telegram telegram = new Telegram();
    private final Engine engine = new Engine();
    private volatile double defaultHistoryYears = 6.5;
    private String corsAllowedOrigins = "http://localhost:5173";

    @Setter
    @Getter
    public static class Backtest {
        private volatile int threads = 50;
        private volatile boolean tracePerSymbol = true;
        private volatile int runAllMaxDays = 400;
    }

    @Setter
    @Getter
    public static class Data {
        private volatile long freshDays = 4;
    }

    @Setter
    @Getter
    public static class Alpaca {
        private String apiKeyId = "";
        private String apiSecretKey = "";
        private String dataBaseUrl = "https://data.alpaca.markets";
        private volatile String feed = "iex";
        private String timeframe = "1Day";
    }

    /** Yahoo Finance's chart endpoint (no key; unofficial, so rate limits and changes come without notice). */
    @Setter
    @Getter
    public static class Yahoo {
        private String baseUrl = "https://query1.finance.yahoo.com";
        /** Yahoo turns away requests without a browser-like User-Agent. */
        private String userAgent =
                "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";
        /** Calls to Yahoo running at once, across backtests and live checks. */
        private int maxConcurrentRequests = 4;

        private int timeoutSeconds = 20;
    }

    @Setter
    @Getter
    public static class ExecutionEngine {
        private String url;
        /** Days of 1Min IBKR history asked for per call; must not exceed ExecutionEngine's market-data.max-intraday-days-per-call. */
        private int intradayDaysPerCall = 10;
        /** Take IBKR live bars from ExecutionEngine's event stream; off: every read pulls what is new from /bars. */
        private boolean liveStream = true;
        /** An IBKR live window nobody read for this long is dropped, and its stream with it. */
        private int liveIdleMinutes = 30;
    }

    @Setter
    @Getter
    public static class Autotrade {
        private volatile int tickSeconds = 30;
    }

    @Setter
    @Getter
    public static class Security {
        /** HMAC key the API's JWTs are signed with: at least 32 bytes, kept secret. */
        private String jwtSecret = "";
        /** How long a login stays valid. */
        private long tokenTtlMinutes = 720;

        private final BootstrapAdmin bootstrapAdmin = new BootstrapAdmin();

        /** The ADMIN created at startup when app_user is empty; ignored once any account exists. */
        @Setter
        @Getter
        public static class BootstrapAdmin {
            private String username = "admin";
            private String password = "";
        }
    }

    @Setter
    @Getter
    public static class Telegram {
        /** Off: no bot is started and nothing is sent. */
        private boolean enabled;

        private String botToken = "";
        /** Without the @; used in link instructions and to accept /command@ThisBot in group chats. */
        private volatile String botUsername = "";
        /** The chat notifications go to (a group's id is negative). */
        private volatile String notifyChatId = "";
        /** Off: nothing goes to the notification chat; the bot still answers commands (app_param telegram.notificationsEnabled). */
        private volatile boolean notificationsEnabled = true;

        private volatile String dailySummaryCron = "0 30 16 * * MON-FRI";
        private volatile String dailySummaryZone = "America/New_York";
    }

    @Setter
    @Getter
    public static class Engine {
        /** systemd unit restarted / stopped by the engine commands (EngineUI and the bot's /restart, /stop). */
        private String serviceName = "decision-engine";
        /** Oneshot systemd unit that runs deploy.sh (pull main, build, restart); started by the deploy command. */
        private String deployServiceName = "deploy-decision-engine";
        /** Oneshot systemd unit that deploys EngineUI (pull main, build, publish); EngineUI has no backend to start it. */
        private String uiDeployServiceName = "deploy-engineui";
    }
}
