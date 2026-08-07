package com.beta.loyalty.dto.analytics;

import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

public record RetentionResponse(
        UUID venueId,
        int months,
        List<CohortRow> cohorts
) {
    // retainedByMonthOffset[0] is the cohort's own size (month 0), [1] is how many of them
    // returned in month+1, [2] in month+2, etc. - the classic cohort retention grid.
    public record CohortRow(YearMonth cohortMonth, long cohortSize, List<Long> retainedByMonthOffset) {}
}
