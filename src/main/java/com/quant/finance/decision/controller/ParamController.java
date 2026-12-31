package com.quant.finance.decision.controller;

import com.quant.finance.decision.param.ParamDto;
import com.quant.finance.decision.param.ParamService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DecisionEngine's runtime parameters (app_param, scope DECISION): each key with the value in use, its default and
 * whether a row overrides it; changes apply without a restart. Reading needs a login; changing needs ADMIN
 * (SecurityConfig).
 */
@Slf4j
@RestController
@RequestMapping("/api/params")
@RequiredArgsConstructor
public class ParamController {

    private final ParamService service;

    @GetMapping
    public List<ParamDto> list() {
        return service.list();
    }

    /** Body {"value": "..."}; 400 with the reason when the value isn't valid for the key, 404 for an unknown key. */
    @PutMapping("/{key}")
    public ParamDto update(@PathVariable String key, @RequestBody ValueRequest request, Authentication auth) {
        log.info("PUT /params/{}", key);
        if (request == null || request.value() == null) {
            throw new IllegalArgumentException("value is required");
        }
        return service.set(key, request.value(), auth.getName());
    }

    /** Removes the override, so the startup value applies again. */
    @PostMapping("/{key}/reset")
    public ParamDto reset(@PathVariable String key, Authentication auth) {
        log.info("POST /params/{}/reset", key);
        return service.reset(key, auth.getName());
    }

    public record ValueRequest(String value) {}
}
