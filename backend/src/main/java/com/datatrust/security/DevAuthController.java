package com.datatrust.security;

import com.datatrust.common.ApiException;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Dev-only login: persona list and token issue. Not registered when {@code AUTH_MODE=entra}. */
@RestController
@RequestMapping("/api/v1/auth")
@ConditionalOnProperty(name = "dt.auth.mode", havingValue = "dev", matchIfMissing = true)
@Tag(name = "Auth (dev)")
public class DevAuthController {

    public record TokenRequest(@NotBlank String persona) {
    }

    private final DevTokenService tokens;

    public DevAuthController(DevTokenService tokens) {
        this.tokens = tokens;
    }

    @GetMapping("/dev-personas")
    public List<DevPersonas.Persona> personas() {
        return DevPersonas.ALL_PERSONAS;
    }

    @PostMapping("/dev-token")
    public DevTokenService.DevToken token(@Valid @RequestBody TokenRequest req) {
        var persona = DevPersonas.find(req.persona())
                .orElseThrow(() -> ApiException.badRequest("Unknown persona '" + req.persona() + "'."));
        return tokens.issue(persona);
    }
}
