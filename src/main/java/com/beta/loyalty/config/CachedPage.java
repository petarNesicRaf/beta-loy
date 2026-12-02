package com.beta.loyalty.config;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;

/**
 * A Page that can be read back from the Redis cache. PageImpl has no constructor Jackson can use,
 * so a cached Page<...> was written fine but failed with a 500 on every cache hit. @Cacheable
 * methods returning a Page wrap their result with {@link #of(Page)}; the API response is unchanged.
 * Sort is not restored from the cache (it is part of the cache key, the content is already sorted).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class CachedPage<T> extends PageImpl<T> {

    @JsonCreator
    CachedPage(@JsonProperty("content") List<T> content,
               @JsonProperty("number") int number,
               @JsonProperty("size") int size,
               @JsonProperty("totalElements") long totalElements) {
        super(content, PageRequest.of(number, Math.max(size, 1)), totalElements);
    }

    public static <T> CachedPage<T> of(Page<T> page) {
        return new CachedPage<>(page.getContent(), page.getNumber(), page.getSize(), page.getTotalElements());
    }
}
