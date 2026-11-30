package com.beta.loyalty.observability;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

@Configuration
@EnableConfigurationProperties(ObservabilityProperties.class)
public class ObservabilityConfig {

    // Registered in the servlet container (not the security chain) with the highest precedence,
    // so it wraps Spring Security's own filter chain (order -100) and therefore covers 401/403
    // responses and rate-limit 429s too.
    @Bean
    public FilterRegistrationBean<RequestLoggingFilter> requestLoggingFilter(ObservabilityProperties props) {
        FilterRegistrationBean<RequestLoggingFilter> registration =
                new FilterRegistrationBean<>(new RequestLoggingFilter(props));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.addUrlPatterns("/*");
        return registration;
    }
}
