package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.auth.JwtService;
import com.quant.finance.decision.auth.UserLoggingFilter;
import feign.Logger;
import feign.RequestInterceptor;
import org.slf4j.MDC;
import feign.codec.ErrorDecoder;
import feign.error.AnnotationErrorDecoder;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(
        name = "execution-engine",
        url = "${application.execution-engine.url:}",
        configuration = ExecutionEngineClient.FeignConfiguration.class)
public interface ExecutionEngineClient {

    @PostMapping(value = "/api/v1/trades/command", consumes = MediaType.APPLICATION_JSON_VALUE)
    String command(@RequestBody TradeCommand command);

    class FeignConfiguration {
        @Bean
        Logger.Level feignLoggerLevel() {
            return Logger.Level.BASIC;
        }

        /**
         * Every call carries a fresh service token (same secret as user logins). When a user triggered the call, the
         * token names them, so ExecutionEngine's logs and orders show decision-engine/&lt;user&gt;.
         */
        @Bean
        RequestInterceptor executionEngineAuth(JwtService jwtService) {
            return template -> {
                String user = MDC.get(UserLoggingFilter.MDC_KEY);
                String actingUser = user == null || UserLoggingFilter.ANONYMOUS_USER.equals(user) ? null : user;
                template.header("Authorization", "Bearer " + jwtService.issueServiceToken(actingUser));
            };
        }

        @Bean
        public ErrorDecoder feignErrorDecoder() {
            return AnnotationErrorDecoder.builderFor(ExecutionEngineClient.class)
                    .build();
        }
    }
}
