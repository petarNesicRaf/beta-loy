package com.beta.loyalty.controller.analytics;

import com.beta.loyalty.dto.analytics.AnalyticsSummaryResponse;
import com.beta.loyalty.dto.analytics.CustomerAnalyticsResponse;
import com.beta.loyalty.dto.analytics.HeatmapResponse;
import com.beta.loyalty.dto.analytics.LapsedCustomersResponse;
import com.beta.loyalty.dto.analytics.RetentionResponse;
import com.beta.loyalty.dto.analytics.RevenueSeriesResponse;
import com.beta.loyalty.dto.analytics.RewardsAnalyticsResponse;
import com.beta.loyalty.security.AuthPrincipal;
import com.beta.loyalty.security.CurrentUser;
import com.beta.loyalty.service.analytics.CustomerAnalyticsService;
import com.beta.loyalty.service.analytics.VenueAnalyticsService;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.UUID;

// Owner-only. venueId is ALWAYS an explicit, tenant-verified path variable (see
// VenueAnalyticsService/CustomerAnalyticsService's requireOwnedVenue) - owners can have
// multiple venues, so there's no single "the JWT's venue" to fall back to the way a rank-and-
// file staff member's token has one. tenantId itself still only ever comes from the JWT.
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/venue/analytics/{venueId}")
@PreAuthorize("hasRole('OWNER')")
@Tag(name = "Venue Analytics", description = "Owner dashboard analytics - rollup-backed summary/revenue/heatmap, Redis-cached per-customer/reward endpoints")
public class VenueAnalyticsController {

    private final VenueAnalyticsService venueAnalyticsService;
    private final CustomerAnalyticsService customerAnalyticsService;

    @GetMapping("/summary")
    public AnalyticsSummaryResponse summary(
            @PathVariable UUID venueId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return venueAnalyticsService.getSummary(tenantId(), venueId, from, to);
    }

    @GetMapping("/revenue")
    public RevenueSeriesResponse revenue(
            @PathVariable UUID venueId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "day") String granularity) {
        return venueAnalyticsService.getRevenueSeries(tenantId(), venueId, from, to, granularity);
    }

    @GetMapping("/heatmap")
    public HeatmapResponse heatmap(
            @PathVariable UUID venueId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return venueAnalyticsService.getHeatmap(tenantId(), venueId, from, to);
    }

    @GetMapping("/customers")
    public CustomerAnalyticsResponse customers(
            @PathVariable UUID venueId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return customerAnalyticsService.getCustomers(tenantId(), venueId, from, to);
    }

    @GetMapping("/retention")
    public RetentionResponse retention(
            @PathVariable UUID venueId,
            @RequestParam(defaultValue = "6") int months) {
        return customerAnalyticsService.getRetention(tenantId(), venueId, months);
    }

    @GetMapping("/lapsed")
    public LapsedCustomersResponse lapsed(
            @PathVariable UUID venueId,
            @RequestParam(defaultValue = "30") int days) {
        return customerAnalyticsService.getLapsed(tenantId(), venueId, days);
    }

    @GetMapping("/rewards")
    public RewardsAnalyticsResponse rewards(
            @PathVariable UUID venueId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return customerAnalyticsService.getRewardsAnalytics(tenantId(), venueId, from, to);
    }

    private UUID tenantId() {
        AuthPrincipal p = CurrentUser.requirePrincipal();
        return p.tenantId();
    }
}
