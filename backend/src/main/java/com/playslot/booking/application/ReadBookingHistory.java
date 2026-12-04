package com.playslot.booking.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.playslot.booking.application.port.in.ReadBookings;
import com.playslot.booking.application.port.out.BookingReadStore;
import com.playslot.booking.application.port.out.BookingReadStore.Row;
import com.playslot.venue.application.port.in.VenueBookingAccess;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class ReadBookingHistory implements ReadBookings {

    private final BookingReadStore store;
    private final VenueBookingAccess access;

    ReadBookingHistory(BookingReadStore store, VenueBookingAccess access) {
        this.store = store;
        this.access = access;
    }

    @Override
    @PreAuthorize("@resourceAccess.isCustomerOwner(authentication, #actorId)")
    public Page customerHistory(UUID actorId, Cursor cursor, int limit) {
        Instant asOf = cursor == null ? store.databaseTime() : cursor.asOf();
        return page(store.customerHistory(actorId, cursor, asOf, limit + 1), limit, asOf);
    }

    @Override
    @PreAuthorize("@resourceAccess.isCustomerOwner(authentication, #actorId)")
    public Booking customerDetail(UUID actorId, UUID bookingId) {
        return store.customerDetail(actorId, bookingId).orElseThrow(Missing::new);
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actorId)")
    public Page venueHistory(UUID actorId, UUID venueId, Cursor cursor, int limit) {
        requireVenueAccess(actorId, venueId);
        Instant asOf = cursor == null ? store.databaseTime() : cursor.asOf();
        return page(store.venueHistory(venueId, cursor, asOf, limit + 1), limit, asOf);
    }

    @Override
    @PreAuthorize("hasRole('PARTNER') && @resourceAccess.isSelf(authentication, #actorId)")
    public Booking venueDetail(UUID actorId, UUID venueId, UUID bookingId) {
        requireVenueAccess(actorId, venueId);
        return store.venueDetail(venueId, bookingId).orElseThrow(Missing::new);
    }

    private void requireVenueAccess(UUID actorId, UUID venueId) {
        if (!access.canReadReservations(actorId, venueId)) {
            throw new Missing();
        }
    }

    private static Page page(List<Row> rows, int limit, Instant asOf) {
        var visible = rows.stream().limit(limit).map(Row::booking).toList();
        var last = rows.size() > limit ? rows.get(limit - 1) : null;
        return new Page(visible, last == null ? null : new Cursor(asOf, last.createdAt(), last.booking().bookingId()), asOf);
    }
}
