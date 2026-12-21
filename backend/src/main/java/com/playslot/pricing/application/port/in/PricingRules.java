package com.playslot.pricing.application.port.in;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface PricingRules {

    long MAX_PAISE = 9_007_199_254_740_991L;

    record Peak(int isoWeekday, int startMinute, int endMinute, long pricePaise) {}

    record Rates(int durationMinutes, long basePaise, Long weekdayPaise, Long weekendPaise, List<Peak> peaks) {}

    record Revision(UUID id, LocalDate effectiveFrom, Rates rates) {}

    record Cell(Instant startsAt, Instant endsAt) {}
    record CourtSport(UUID courtId, UUID sportId) {}

    enum RateKind { BASE, WEEKDAY, WEEKEND, PEAK }

    record Line(Cell cell, UUID rateRevisionId, RateKind kind, long amountPaise) {}

    record Selection(List<Line> lines, long totalPaise) {
        public Selection {
            lines = List.copyOf(lines);
        }
    }

    enum Failure { INVALID_RULES, REVISION_CONFLICT, INVALID_SELECTION, PRICE_LIMIT }

    final class Rejected extends RuntimeException {
        private final Failure failure;

        public Rejected(Failure failure, String detail) {
            super(detail);
            this.failure = failure;
        }

        public Failure failure() {
            return failure;
        }
    }

    Revision configure(UUID actor, UUID venueId, UUID courtId, UUID sportId, LocalDate effectiveFrom, Rates rates);

    /** Prices an already scoped, ordered inventory selection in INR paise. */
    Optional<Selection> price(UUID courtId, UUID sportId, List<Cell> cells);

    /** Prices eligible cells individually. Cells without a matching rate are omitted. */
    Map<Cell, Line> priceCells(UUID courtId, UUID sportId, List<Cell> cells);

    /** Prices cells after the caller has resolved a public, active court and its enabled sports in the same transaction. */
    Map<Cell, Line> priceScopedCells(UUID courtId, UUID sportId, ZoneId zone, List<Cell> cells);
    Map<CourtSport, Map<Cell, Line>> priceScopedCells(ZoneId zone, Map<CourtSport, List<Cell>> selections);
}
