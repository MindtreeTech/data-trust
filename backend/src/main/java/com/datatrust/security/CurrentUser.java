package com.datatrust.security;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/** The caller, resolved from the JWT: person id, name, roles and visible domains ({@code *} = all). */
public record CurrentUser(String id, String name, Set<String> roles, Set<String> domains) {

    public static final String ALL_DOMAINS = "*";

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    public boolean hasAnyRole(String... any) {
        for (String r : any) {
            if (roles.contains(r)) {
                return true;
            }
        }
        return false;
    }

    public boolean allDomains() {
        return domains.contains(ALL_DOMAINS);
    }

    public boolean canSeeDomain(String code) {
        return allDomains() || domains.contains(code);
    }

    public boolean isAdmin() {
        return hasRole(Roles.ADMIN);
    }

    public boolean isSteward() {
        return hasRole(Roles.STEWARD);
    }

    /** Stewards and admins see restricted datasets of every domain they can see. */
    public boolean privileged() {
        return isSteward() || isAdmin();
    }

    public List<String> sortedRoles() {
        return roles.stream().sorted().toList();
    }

    public List<String> sortedDomains() {
        return domains.stream().sorted().toList();
    }

    public static CurrentUser of(String id, String name, Collection<String> roles, Collection<String> domains) {
        return new CurrentUser(id, name, Set.copyOf(roles), Set.copyOf(domains));
    }
}
