package com.quant.finance.decision.controller;

import com.quant.finance.decision.auth.AuthDtos.CreateUserRequest;
import com.quant.finance.decision.auth.AuthDtos.ResetPasswordRequest;
import com.quant.finance.decision.auth.AuthDtos.UserDto;
import com.quant.finance.decision.auth.AuthService;
import com.quant.finance.decision.telegram.TelegramLinkService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Account management; SecurityConfig limits all of it to ADMINs. */
@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

    private final AuthService authService;
    private final TelegramLinkService telegramLinks;

    @GetMapping
    public List<UserDto> list() {
        return authService.list();
    }

    @PostMapping
    public UserDto create(@RequestBody CreateUserRequest request) {
        return authService.create(request.username(), request.password(), request.role());
    }

    @PutMapping("/{username}/enabled")
    public UserDto setEnabled(
            @AuthenticationPrincipal Jwt jwt, @PathVariable String username, @RequestParam boolean enabled) {
        return authService.setEnabled(jwt.getSubject(), username, enabled);
    }

    @DeleteMapping("/{username}/telegram")
    public void unlinkTelegram(@PathVariable String username) {
        telegramLinks.unlink(username);
    }

    @PutMapping("/{username}/password")
    public void resetPassword(@PathVariable String username, @RequestBody ResetPasswordRequest request) {
        authService.resetPassword(username, request.password());
    }
}
