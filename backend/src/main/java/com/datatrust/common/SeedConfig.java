package com.datatrust.common;

import com.datatrust.security.AuthProperties;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.flywaydb.core.api.Location;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Adds the synthetic seed ({@code classpath:db/seed}) to Flyway when seeding is enabled: {@code DT_SEED_ENABLED}
 * if set, otherwise whenever {@code AUTH_MODE=dev}. Seed migrations use high version numbers, so out-of-order is
 * enabled with the seed so that later schema migrations still apply to a seeded dev database.
 */
@Configuration
public class SeedConfig {

    public static final String SEED_LOCATION = "classpath:db/seed";

    public static boolean seedEnabled(String explicit, AuthProperties auth) {
        if (explicit != null && !explicit.isBlank()) {
            return Boolean.parseBoolean(explicit.trim());
        }
        return auth.dev();
    }

    @Bean
    public FlywayConfigurationCustomizer seedLocationCustomizer(@Value("${dt.seed.enabled:}") String explicit,
            AuthProperties auth) {
        return cfg -> {
            if (!seedEnabled(explicit, auth)) {
                return;
            }
            List<String> locations = new ArrayList<>(Arrays.stream(cfg.getLocations()).map(Location::getDescriptor).toList());
            if (!locations.contains(SEED_LOCATION)) {
                locations.add(SEED_LOCATION);
            }
            cfg.locations(locations.toArray(String[]::new)).outOfOrder(true);
        };
    }
}
