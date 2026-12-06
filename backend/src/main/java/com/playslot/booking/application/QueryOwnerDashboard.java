package com.playslot.booking.application;

import java.math.BigInteger;
import java.time.Clock;
import java.util.UUID;

import com.playslot.booking.application.port.in.ReadBookings;
import com.playslot.booking.application.port.in.ReadOwnerDashboard;
import com.playslot.booking.application.port.out.OwnerDashboardStore;
import com.playslot.venue.application.port.in.VenueBookingAccess;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class QueryOwnerDashboard implements ReadOwnerDashboard {
    private final VenueBookingAccess access;
    private final OwnerDashboardStore store;
    private final Clock clock;

    QueryOwnerDashboard(VenueBookingAccess access, OwnerDashboardStore store, Clock clock) {
        this.access = access;
        this.store = store;
        this.clock = clock;
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actorId)")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Dashboard read(UUID actorId, UUID venueId) {
        if (!access.canReadOwnerDashboard(actorId, venueId)) throw new ReadBookings.Missing();
        var zone = store.timeZone(venueId).orElseThrow(ReadBookings.Missing::new);
        var now = clock.instant();
        var from = now.atZone(zone).toLocalDate();
        var until = from.plusDays(7);
        var end = until.atStartOfDay(zone).toInstant();
        var courts = store.courts(venueId, from.atStartOfDay(zone).toInstant(), end);
        return new Dashboard(zone.getId(), from, until, now, "INR",
            courts.stream().mapToLong(Court::bookedSlots).sum(), courts.stream().mapToLong(Court::bookableSlots).sum(),
            courts.stream().map(court -> new BigInteger(court.grossBookingValuePaise()))
                .reduce(BigInteger.ZERO, BigInteger::add).toString(),
            courts, store.upcoming(venueId, now, end));
    }
}
