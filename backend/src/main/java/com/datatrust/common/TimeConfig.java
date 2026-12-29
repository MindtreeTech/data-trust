package com.datatrust.common;

import com.datatrust.common.time.BusinessCalendar;
import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class TimeConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public BusinessCalendar businessCalendar(@Value("${dt.business-tz:Australia/Sydney}") String zone) {
        return new BusinessCalendar(ZoneId.of(zone));
    }
}
