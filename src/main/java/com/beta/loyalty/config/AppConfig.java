package com.beta.loyalty.config;

import com.beta.loyalty.security.AuthProperties;
import com.beta.loyalty.security.jwt.JwtProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({JwtProperties.class, AuthProperties.class})
public class AppConfig {
}
