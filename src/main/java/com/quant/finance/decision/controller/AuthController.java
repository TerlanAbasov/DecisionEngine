package com.quant.finance.decision.controller;

import com.quant.finance.decision.auth.AuthDtos.ChangePasswordRequest;
import com.quant.finance.decision.auth.AuthDtos.LoginRequest;
import com.quant.finance.decision.auth.AuthDtos.LoginResponse;
import com.quant.finance.decision.auth.AuthDtos.MeDto;
import com.quant.finance.decision.auth.AuthDtos.TelegramLinkCodeDto;
import com.quant.finance.decision.auth.AuthService;
import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.telegram.TelegramLinkService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Login (the only open /api endpoint), who-am-I, changing your own password, and linking Telegram. */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final TelegramLinkService telegramLinks;
    private final ApplicationProperties properties;

    @PostMapping("/login")
    public LoginResponse login(@RequestBody LoginRequest request) {
        return authService.login(request.username(), request.password());
    }

    @GetMapping("/me")
    public MeDto me(@AuthenticationPrincipal Jwt jwt) {
        return authService.me(jwt.getSubject());
    }

    /** A one-time code (10 minutes) to send DecisionEngine's Telegram bot as /link CODE. */
    @PostMapping("/telegram/link-code")
    public TelegramLinkCodeDto telegramLinkCode(@AuthenticationPrincipal Jwt jwt) {
        TelegramLinkService.LinkCode code = telegramLinks.newCode(jwt.getSubject());
        return new TelegramLinkCodeDto(
                code.code(), code.expiresAt(), properties.getTelegram().getBotUsername());
    }

    @DeleteMapping("/telegram")
    public void unlinkTelegram(@AuthenticationPrincipal Jwt jwt) {
        telegramLinks.unlink(jwt.getSubject());
    }

    @PostMapping("/password")
    public void changePassword(@AuthenticationPrincipal Jwt jwt, @RequestBody ChangePasswordRequest request) {
        authService.changePassword(jwt.getSubject(), request.currentPassword(), request.newPassword());
    }
}
