package com.datatrust.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.datatrust.common.person.Person;
import com.datatrust.common.person.PersonService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class CurrentUserProviderTest {

    PersonService people = mock(PersonService.class);
    CurrentUserProvider provider = new CurrentUserProvider(people);

    static Jwt.Builder jwt() {
        return Jwt.withTokenValue("t").header("alg", "none").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
    }

    @Test
    void devTokenClaims() {
        var u = provider.fromJwt(jwt().subject("p-owner").claim("name", "Finance Data (F. Owner)")
                .claim("roles", List.of("DataOwner", "DataConsumer")).claim("domains", List.of("FIN")).build());
        assertThat(u.id()).isEqualTo("p-owner");
        assertThat(u.canSeeDomain("FIN")).isTrue();
        assertThat(u.canSeeDomain("PROC")).isFalse();
        assertThat(u.privileged()).isFalse();
    }

    @Test
    void entraOidMapsToPersonAndOwnedDomains() {
        when(people.findByEntraOid("oid-1")).thenReturn(Optional.of(new Person("p-owner2", "Procurement", null, null, "oid-1")));
        when(people.ownedDomains("p-owner2")).thenReturn(List.of("PROC"));
        var u = provider.fromJwt(jwt().subject("xyz").claim("oid", "oid-1").claim("roles", List.of("DataOwner")).build());
        assertThat(u.id()).isEqualTo("p-owner2");
        assertThat(u.name()).isEqualTo("Procurement");
        assertThat(u.domains()).containsExactly("PROC");
    }

    @Test
    void entraUsersWithoutDomainsClaimSeeAllDomains() {
        when(people.findByEntraOid("oid-2")).thenReturn(Optional.empty());
        var u = provider.fromJwt(jwt().subject("s").claim("oid", "oid-2").claim("roles", List.of("DataSteward")).build());
        assertThat(u.id()).isEqualTo("oid:oid-2");
        assertThat(u.allDomains()).isTrue();
        assertThat(u.privileged()).isTrue();
    }

    @Test
    void visibilityRules() {
        var owner = CurrentUser.of("p-owner", "o", List.of("DataOwner"), List.of("FIN"));
        var consumer = CurrentUser.of("p-consumer", "c", List.of("DataConsumer"), List.of("*"));
        var steward = CurrentUser.of("p-steward", "s", List.of("DataSteward"), List.of("*"));
        assertThat(Visibility.canSee(owner, "FIN", "INTERNAL", "p-x", "p-owner")).isTrue();
        assertThat(Visibility.canSee(owner, "PROC", "INTERNAL", "p-x", "p-owner2")).isFalse();
        assertThat(Visibility.canSee(consumer, "CUST", "RESTRICTED", "p-cust", "p-cust")).isFalse();
        assertThat(Visibility.canSee(consumer, "CUST", "CONFIDENTIAL", "p-cust", "p-cust")).isTrue();
        assertThat(Visibility.canSee(steward, "CUST", "RESTRICTED", "p-cust", "p-cust")).isTrue();
        assertThat(Visibility.canSee(owner, "FIN", "RESTRICTED", "p-x", "p-owner")).isTrue();
        assertThat(Visibility.params(owner)).containsEntry("vAll", 0).containsEntry("vPriv", 0);
    }
}
