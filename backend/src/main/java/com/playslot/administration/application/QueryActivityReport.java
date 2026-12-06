package com.playslot.administration.application;

import java.math.BigInteger;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.playslot.administration.application.port.in.ReadActivityReport;
import com.playslot.administration.application.port.out.ActivityReportStore;
import com.playslot.venue.application.port.in.VenueBookingAccess;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class QueryActivityReport implements ReadActivityReport {
    private static final int MAX_COURTS = 10000;
    private static final Totals EMPTY = new Totals(0, 0, 0, 0, 0, 0, 0, 0, "0", 0, "0");
    private final ActivityReportStore store;
    private final VenueBookingAccess access;

    QueryActivityReport(ActivityReportStore store, VenueBookingAccess access) {
        this.store = store;
        this.access = access;
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actorId)")
    public Report owner(UUID actorId, UUID venueId, LocalDate from, LocalDate until) {
        if (!access.canReadOwnerDashboard(actorId, venueId)) throw new Rejected(Failure.MISSING);
        return read(venueId, from, until);
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    public Report admin(UUID venueId, LocalDate from, LocalDate until) {
        return read(venueId, from, until);
    }

    private Report read(UUID venueId, LocalDate from, LocalDate until) {
        long days = ChronoUnit.DAYS.between(from, until);
        if (from.getYear() < 1900 || until.getYear() > 9999 || days < 1 || days > 93) {
            throw new Rejected(Failure.INVALID_DATES);
        }
        var zone = venueId == null ? ZoneOffset.UTC : store.venueZone(venueId).orElseThrow(() -> new Rejected(Failure.MISSING));
        var rows = store.rows(venueId, from.atStartOfDay(zone).toInstant(), until.atStartOfDay(zone).toInstant(),
            MAX_COURTS + 1);
        if (rows.size() > MAX_COURTS) throw new Rejected(Failure.TOO_LARGE);
        return new Report(from, until, zone.getId(), "INR", rows.stream().map(Court::totals)
            .reduce(EMPTY, QueryActivityReport::add), rows);
    }

    private static Totals add(Totals left, Totals right) {
        return new Totals(left.bookings() + right.bookings(), left.pending() + right.pending(),
            left.confirmed() + right.confirmed(), left.completed() + right.completed(),
            left.cancelled() + right.cancelled(), left.expired() + right.expired(),
            left.bookedSlots() + right.bookedSlots(), left.bookableSlots() + right.bookableSlots(),
            sum(left.grossPaise(), right.grossPaise()), left.refunds() + right.refunds(),
            sum(left.refundedPaise(), right.refundedPaise()));
    }

    private static String sum(String left, String right) {
        return new BigInteger(left).add(new BigInteger(right)).toString();
    }
}
