package com.beta.loyalty.security.ratelimit;

import com.beta.loyalty.service.auth.LoginAttemptService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.context.annotation.Bean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

// The real config-binding path (record constructors + @DefaultValue + @Validated) and the bean
// graph the app relies on - without needing Postgres/Redis, which the full-context tests do.
class RateLimitWiringTest {

    @Configuration
    @EnableConfigurationProperties(RateLimitProperties.class)
    @Import({RedisCounter.class, RateLimitMetrics.class, RateLimiter.class, LoginAttemptService.class})
    static class TestConfig {
        @Bean
        StringRedisTemplate stringRedisTemplate() {
            return mock(StringRedisTemplate.class);
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(TestConfig.class);

    @Test
    void emptyConfigurationStartsWithDefaults() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            RateLimitProperties props = ctx.getBean(RateLimitProperties.class);
            assertThat(props.enabled()).isTrue();
            assertThat(props.auth().limit()).isEqualTo(10);
            assertThat(props.strict().limit()).isEqualTo(20);
            assertThat(props.api().limit()).isEqualTo(120);
            assertThat(props.trustedProxyHops()).isZero();
            assertThat(props.loginLockout().maxFailures()).isEqualTo(5);
            assertThat(ctx).hasSingleBean(RateLimiter.class).hasSingleBean(LoginAttemptService.class);
        });
    }

    @Test
    void explicitConfigurationIsBound() {
        runner.withPropertyValues(
                "app.ratelimit.auth.limit=3",
                "app.ratelimit.auth.window-seconds=30",
                "app.ratelimit.strict-paths=/api/x/**,/api/y",
                "app.ratelimit.trusted-proxy-hops=2",
                "app.ratelimit.login-lockout.max-failures=7"
        ).run(ctx -> {
            RateLimitProperties props = ctx.getBean(RateLimitProperties.class);
            assertThat(props.auth()).isEqualTo(new RateLimitProperties.Bucket(3, 30));
            assertThat(props.strictPaths()).containsExactly("/api/x/**", "/api/y");
            assertThat(props.trustedProxyHops()).isEqualTo(2);
            assertThat(props.loginLockout().maxFailures()).isEqualTo(7);
            assertThat(props.loginLockout().lockSeconds()).isEqualTo(900);
        });
    }

    @Test
    void invalidValuesFailStartupInsteadOfTheFirstRequest() {
        runner.withPropertyValues("app.ratelimit.api.limit=0", "app.ratelimit.api.window-seconds=60")
                .run(ctx -> assertThat(ctx).hasFailed());

        runner.withPropertyValues("app.ratelimit.auth.limit=5") // window-seconds left out
                .run(ctx -> assertThat(ctx).hasFailed());
    }
}
