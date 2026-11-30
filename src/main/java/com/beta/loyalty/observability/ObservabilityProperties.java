package com.beta.loyalty.observability;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.observability")
public record ObservabilityProperties(
        // One access-log line per request (method, path, status, duration, user). The
        // request id header + MDC are always applied, independent of this switch.
        @DefaultValue("true") boolean requestLogging,
        // Requests slower than this are logged at WARN so they stand out.
        @DefaultValue("1000") @Min(1) long slowRequestMs
) {}
