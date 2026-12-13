package com.quant.finance.decision;

import com.quant.finance.decision.autotrade.ExecutionEngineClient;
import com.quant.finance.decision.client.AlpacaClient;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.core.env.Environment;

@SpringBootApplication
@EnableFeignClients(clients = {ExecutionEngineClient.class, AlpacaClient.class})
@Slf4j
public class DecisionEngineApplication {
    public static void main(String[] args) {
        // English-only app: number and date formatting must not follow the host's locale (az/tr print 1,50)
        Locale.setDefault(Locale.US);
        System.setProperty("spring.devtools.restart.enabled", "false");
        SpringApplication app = new SpringApplication(DecisionEngineApplication.class);
        Environment env = app.run(args).getEnvironment();
        logApplicationStartup(env);
    }

    private static void logApplicationStartup(Environment env) {
        String protocol = "http";
        if (env.getProperty("server.ssl.key-store") != null) {
            protocol = "https";
        }
        String serverPort = env.getProperty("local.server.port");
        String contextPath = env.getProperty("server.servlet.context-path");
        if (StringUtils.isBlank(contextPath)) {
            contextPath = "/";
        }
        String hostAddress = "localhost";
        try {
            hostAddress = InetAddress.getLocalHost().getHostAddress();
        } catch (UnknownHostException e) {
            log.warn("The host name could not be determined, using `localhost` as fallback");
        }
        log.info(
                "Application '{}' is running! Access URLs: Local={}://localhost:{}{} "
                        + "External: {}://{}:{}{} Profile(s): {}",
                env.getProperty("spring.application.name"),
                protocol,
                serverPort,
                contextPath,
                protocol,
                hostAddress,
                serverPort,
                contextPath,
                env.getActiveProfiles());
    }
}
