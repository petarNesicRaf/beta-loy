package com.beta.loyalty.config;

import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;

import java.time.Duration;
import java.util.Map;

@Configuration
public class RedisConfig {

    @Bean
    public RedisCacheManager cacheManager(RedisConnectionFactory connectionFactory) {
        // Jackson 3 serializer: handles java.time (OffsetDateTime in reward/analytics DTOs) out of
        // the box - the old Jackson 2 one failed on them. Values carry their class name so they
        // can be read back; only our own DTOs and JDK/Spring Data value types may be instantiated.
        var typeValidator = BasicPolymorphicTypeValidator.builder()
                .allowIfSubType("com.beta.loyalty.")
                .allowIfSubType("java.")
                .allowIfSubType("org.springframework.data.domain.")
                .build();
        var valueSerializer = GenericJacksonJsonRedisSerializer.builder()
                .enableDefaultTyping(typeValidator)
                .enableSpringCacheNullValueSupport()
                .build();

        RedisCacheConfiguration defaults = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofMinutes(10))
                // bump the prefix when the cached format changes, so old entries are simply ignored
                .computePrefixWith(cacheName -> "v2:" + cacheName + "::")
                .serializeKeysWith(RedisSerializationContext.SerializationPair
                        .fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair
                        .fromSerializer(valueSerializer));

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
