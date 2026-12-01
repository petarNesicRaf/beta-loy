package com.beta.loyalty.config;

import com.beta.loyalty.security.AuthProperties;
import com.beta.loyalty.security.jwt.JwtProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
@EnableConfigurationProperties({JwtProperties.class, AuthProperties.class, ReceiptProperties.class})
public class AppConfig {

    // Injectable "now", so time-based rules (e.g. receipt max age) can be tested with a fixed clock.
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
