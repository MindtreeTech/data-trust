package com.datatrust.integration;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration
public class IntegrationConfig {

    @Bean
    public IntegrationGateway integrationGateway(IntegrationMessageRepository messages, JsonMapper json, Clock clock,
            IntegrationProperties props) {
        boolean live = "live".equalsIgnoreCase(props.mode());
        return new RecordingIntegrationGateway(messages, json, clock, props, live);
    }
}
