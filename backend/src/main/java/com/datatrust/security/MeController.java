package com.datatrust.security;

import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Identity")
public class MeController {

    public record Me(String id, String name, List<String> roles, List<String> domains) {
    }

    private final CurrentUserProvider users;

    public MeController(CurrentUserProvider users) {
        this.users = users;
    }

    @GetMapping("/me")
    public Me me() {
        CurrentUser u = users.current();
        return new Me(u.id(), u.name(), u.sortedRoles(), u.sortedDomains());
    }
}
