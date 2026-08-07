package com.beta.loyalty.controller.analytics;

import com.beta.loyalty.service.analytics.VenueStatsRollupService;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

// Platform-admin only - recomputes the rollup across EVERY venue/tenant, so it must not be
// reachable by an individual owner. Everyday reads/writes of a single venue's rollup happen
// implicitly via the nightly job; this is the manual "rebuild history" escape hatch.
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/venue/analytics/admin")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
@Tag(name = "Analytics Admin", description = "Backfill/rebuild the venue stats rollup")
public class AnalyticsAdminController {

    private final VenueStatsRollupService rollupService;

    // Synchronous - blocks until every day in the range is recomputed. Fine for the
    // range sizes this is meant for (backfilling a newly onboarded venue, rebuilding after a
    // metric change); a genuinely multi-year full-platform rebuild would want an async job
    // instead, which is out of scope here.
    @PostMapping("/backfill")
    public BackfillResult backfill(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        rollupService.backfill(from, to);
        return new BackfillResult(from, to, ChronoUnit.DAYS.between(from, to) + 1);
    }

    public record BackfillResult(LocalDate from, LocalDate to, long daysRecomputed) {}
}
