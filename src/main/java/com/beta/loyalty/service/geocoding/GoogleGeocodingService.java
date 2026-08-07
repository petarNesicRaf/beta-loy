package com.beta.loyalty.service.geocoding;

import com.beta.loyalty.config.GeocodingProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Resolves venue addresses to coordinates via the Google Geocoding API.
 * Fails soft: any missing config, unresolved address, or network/API error
 * yields Optional.empty() rather than an exception, so venue creation/update
 * never breaks because a third-party lookup failed.
 */
@Slf4j
@Service
public class GoogleGeocodingService implements GeocodingService {

    private static final String BASE_URL = "https://maps.googleapis.com/maps/api/geocode";

    private final RestClient restClient;
    private final String apiKey;

    public GoogleGeocodingService(GeocodingProperties props, RestClient.Builder builder) {
        this.apiKey = props.apiKey();
        this.restClient = builder
                .baseUrl(BASE_URL)
                .build();
    }

    @Override
    public Optional<GeoPoint> geocode(String address, String city, String country) {
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("Geocoding skipped: app.geocoding.api-key is not configured");
            return Optional.empty();
        }

        String fullAddress = Stream.of(address, city, country)
                .filter(s -> s != null && !s.isBlank())
                .collect(Collectors.joining(", "));
        if (fullAddress.isBlank()) {
            return Optional.empty();
        }

        try {
            GeocodeResponse resp = restClient.get()
                    .uri(uriBuilder -> uriBuilder.path("/json")
                            .queryParam("address", fullAddress)
                            .queryParam("key", apiKey)
                            .build())
                    .retrieve()
                    .body(GeocodeResponse.class);

            if (resp == null || !"OK".equals(resp.status()) || resp.results() == null || resp.results().isEmpty()) {
                log.warn("Geocoding did not resolve address '{}': status={}",
                        fullAddress, resp != null ? resp.status() : "no response");
                return Optional.empty();
            }

            GeocodeResponse.Location loc = resp.results().get(0).geometry().location();
            return Optional.of(new GeoPoint(loc.lat(), loc.lng()));
        } catch (Exception e) {
            log.warn("Geocoding request failed for address '{}': {}", fullAddress, e.getMessage());
            return Optional.empty();
        }
    }

    // Minimal shape of the Google Geocoding API response - only the fields we need.
    private record GeocodeResponse(String status, List<Result> results) {
        private record Result(Geometry geometry) {}
        private record Geometry(Location location) {}
        private record Location(double lat, double lng) {}
    }
}