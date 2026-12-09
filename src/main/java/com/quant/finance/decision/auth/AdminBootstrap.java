package com.quant.finance.decision.auth;

import com.quant.finance.decision.config.ApplicationProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates the first ADMIN from application.security.bootstrap-admin while no account exists, so someone can log in. */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminBootstrap implements ApplicationRunner {

    private final AppUserRepository users;
    private final AuthService authService;
    private final ApplicationProperties properties;

    @Override
    public void run(ApplicationArguments args) {
        if (users.count() > 0) {
            return;
        }
        ApplicationProperties.Security.BootstrapAdmin admin =
                properties.getSecurity().getBootstrapAdmin();
        if (admin.getPassword() == null || admin.getPassword().isBlank()) {
            log.warn(
                    "No user accounts exist and application.security.bootstrap-admin.password is not set: nobody can log in");
            return;
        }
        authService.create(admin.getUsername(), admin.getPassword(), Role.ADMIN);
        log.info("Created bootstrap admin '{}' — change its password after the first login", admin.getUsername());
    }
}
