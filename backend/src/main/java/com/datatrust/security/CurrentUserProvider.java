package com.datatrust.security;

import com.datatrust.common.ApiException;
import com.datatrust.common.person.Person;
import com.datatrust.common.person.PersonService;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Resolves the {@link CurrentUser} from the JWT. Dev tokens carry {@code sub}, {@code name}, {@code roles},
 * {@code domains}. Entra tokens carry {@code oid}, which maps to a person via {@code dt.person.entra_oid};
 * without a {@code domains} claim, owners who are not stewards, engineers or admins see the domains they own,
 * everyone else sees all domains.
 */
@Component
public class CurrentUserProvider {

    private final PersonService people;

    public CurrentUserProvider(PersonService people) {
        this.people = people;
    }

    public CurrentUser current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwtAuth) {
            return fromJwt(jwtAuth.getToken());
        }
        throw new ApiException(HttpStatus.UNAUTHORIZED, "Unauthorized", "Authentication is required.");
    }

    CurrentUser fromJwt(Jwt jwt) {
        Set<String> roles = new LinkedHashSet<>(strings(jwt.getClaim("roles")));
        String id = jwt.getSubject();
        String name = jwt.getClaimAsString("name");
        String oid = jwt.getClaimAsString("oid");
        if (oid != null && !oid.isBlank()) {
            Optional<Person> p = people.findByEntraOid(oid);
            if (p.isPresent()) {
                id = p.get().id();
                if (name == null) {
                    name = p.get().displayName();
                }
            } else {
                id = "oid:" + oid;
            }
        }
        if (name == null) {
            name = jwt.getClaimAsString("preferred_username");
        }
        List<String> domains = strings(jwt.getClaim("domains"));
        if (domains.isEmpty()) {
            boolean ownerOnly = roles.contains(Roles.OWNER)
                    && !roles.contains(Roles.STEWARD) && !roles.contains(Roles.ADMIN) && !roles.contains(Roles.ENGINEER)
                    && !roles.contains(Roles.OFFICE_LEAD);
            domains = ownerOnly ? people.ownedDomains(id) : List.of(CurrentUser.ALL_DOMAINS);
        }
        return CurrentUser.of(id, name == null ? id : name, roles, domains);
    }

    private static List<String> strings(Object claim) {
        List<String> out = new ArrayList<>();
        if (claim instanceof Collection<?> c) {
            for (Object o : c) {
                if (o != null) {
                    out.add(o.toString());
                }
            }
        } else if (claim instanceof String s && !s.isBlank()) {
            for (String part : s.split("[ ,]")) {
                if (!part.isBlank()) {
                    out.add(part);
                }
            }
        }
        return out;
    }
}
