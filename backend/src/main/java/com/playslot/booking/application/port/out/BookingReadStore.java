package com.playslot.booking.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.booking.application.port.in.ReadBookings.Booking;
import com.playslot.booking.application.port.in.ReadBookings.Cursor;

public interface BookingReadStore {

    record Row(Booking booking, Instant createdAt) {}

    Instant databaseTime();

    List<Row> customerHistory(UUID customerId, Cursor cursor, Instant asOf, int limit);

    Optional<Booking> customerDetail(UUID customerId, UUID bookingId);

    List<Row> venueHistory(UUID venueId, Cursor cursor, Instant asOf, int limit);

    Optional<Booking> venueDetail(UUID venueId, UUID bookingId);
}
