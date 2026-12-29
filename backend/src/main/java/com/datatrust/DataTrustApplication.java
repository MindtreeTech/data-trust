package com.datatrust;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * DataTrust API: a modular monolith. Modules (top-level packages) talk through public services and
 * Spring application events, never through each other's repositories.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class DataTrustApplication {

    public static void main(String[] args) {
        SpringApplication.run(DataTrustApplication.class, args);
    }
}
