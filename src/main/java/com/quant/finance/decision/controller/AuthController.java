package com.quant.finance.decision.controller;

import com.quant.finance.decision.auth.AuthDtos.ChangePasswordRequest;
import com.quant.finance.decision.auth.AuthDtos.LoginRequest;
import com.quant.finance.decision.auth.AuthDtos.LoginResponse;
import com.quant.finance.decision.auth.AuthDtos.MeDto;
import com.quant.finance.decision.auth.AuthService;
import com.quant.finance.decision.auth.JwtService;
import com.quant.finance.decision.auth.Role;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Login (the only open /api endpoint), who-am-I, and changing your own password. */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/login")
    public LoginResponse login(@RequestBody LoginRequest request) {
        return authService.login(request.username(), request.password());
    }

    @GetMapping("/me")
    public MeDto me(@AuthenticationPrincipal Jwt jwt) {
        return new MeDto(jwt.getSubject(), Role.valueOf(jwt.getClaimAsString(JwtService.ROLE_CLAIM)));
    }

    @PostMapping("/password")
    public void changePassword(@AuthenticationPrincipal Jwt jwt, @RequestBody ChangePasswordRequest request) {
        authService.changePassword(jwt.getSubject(), request.currentPassword(), request.newPassword());
    }
}
