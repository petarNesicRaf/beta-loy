package com.beta.loyalty.config;

import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.util.Map;

@Configuration
public class RedisConfig {

    @Bean
    public RedisCacheManager cacheManager(RedisConnectionFactory connectionFactory) {
        RedisCacheConfiguration defaults = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofMinutes(10))
                .serializeKeysWith(RedisSerializationContext.SerializationPair
                        .fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair
                        .fromSerializer(new GenericJackson2JsonRedisSerializer()));

        Map<String, RedisCacheConfiguration> perCacheConfig = Map.of(
                "venues",       defaults.entryTtl(Duration.ofMinutes(10)),
                "venue-rewards", defaults.entryTtl(Duration.ofMinutes(10)),
                // Per-customer/reward analytics (CustomerAnalyticsService) - these hit raw
                // data, not the daily rollup, so they're kept off the fast path with a longer TTL.
                "analytics-customers",  defaults.entryTtl(Duration.ofHours(1)),
                "analytics-retention",  defaults.entryTtl(Duration.ofHours(1)),
                "analytics-lapsed",     defaults.entryTtl(Duration.ofHours(1)),
                "analytics-rewards",    defaults.entryTtl(Duration.ofHours(1))
        );

        return RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(defaults)
                .withInitialCacheConfigurations(perCacheConfig)
                .build();
    }
}
